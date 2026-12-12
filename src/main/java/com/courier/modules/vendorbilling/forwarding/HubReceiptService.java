package com.courier.modules.vendorbilling.forwarding;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.manifest.application.ManifestService;
import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.shipment.application.ShipmentBoxService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentBox;
import com.courier.modules.shipment.domain.ShipmentBoxRepository;
import com.courier.modules.shipment.domain.ShipmentBoxStatus;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.BoxExceptionKind;
import com.courier.modules.vendorbilling.domain.ManifestBoxException;
import com.courier.modules.vendorbilling.domain.ManifestBoxExceptionRepository;
import com.courier.modules.vendorbilling.portal.PartnerPortalAccess;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The vendor hub's check-in of a forwarding manifest (phase 8). The vendor scans each box label it received; boxes on the
 * manifest but not scanned are SHORT, boxes scanned but not on it are EXCESS, and both are kept as exceptions for an admin
 * to resolve. The money does not change here: the linehaul line was priced when the manifest left, and a short box is
 * settled with a note. Shipment statuses are not changed either (the usual In Scan does that).
 *
 * <p>The vendor's branch manager (partner portal) does this for manifests it is the vendor or delivery branch of; a
 * company admin may do it for any manifest (co-loaders and vendors without logins).
 */
@Service
@RequiredArgsConstructor
public class HubReceiptService {

    static final String READERS = "hasRole('COMPANY_ADMIN') or @partnerPortalAccess.callerPartner().isPresent()";
    static final String ADMIN = "hasRole('COMPANY_ADMIN')";

    private final ManifestRepository manifests;
    private final ManifestService manifestService;
    private final ShipmentRepository shipments;
    private final ShipmentBoxService boxService;
    private final ShipmentBoxRepository boxes;
    private final ManifestBoxExceptionRepository exceptions;
    private final BranchRepository branches;
    private final CoLoaderRepository coLoaders;
    private final PartnerPortalAccess access;
    private final AuditService audit;

    /** A manifest in the hub's list: where it came from and with whom, its size, and its check-in. */
    public record HubManifest(UUID id, String manifestNumber, String stage, String fromBranch, String coLoader,
                              String forwardingNumber, String sealNumber, String transportMode, Instant dispatchedAt,
                              int shipments, int boxes, Instant hubReceivedAt, long shortBoxes, long excessBoxes) {
    }

    /** A box expected on the manifest; {@code exception} is SHORT once checked in without it. */
    public record ExpectedBox(String label, String shipmentNumber, int boxNo, String exception) {
    }

    public record ExceptionView(UUID id, UUID manifestId, String manifestNumber, BoxExceptionKind kind, String label,
                                Instant foundAt, Instant resolvedAt, String resolution) {
    }

    public record Detail(HubManifest manifest, List<ExpectedBox> boxes, List<ExceptionView> exceptions) {
    }

    /** What the check-in found: how many were expected and scanned in, and the short and excess labels. */
    public record Receipt(int expected, int received, List<String> shortLabels, List<String> excessLabels) {
    }

    // ---------------------------------------------------------------- reading

    /** The vendor's manifests on their way or checked in within the last week (60 days back at most). */
    @Transactional
    @PreAuthorize(READERS)
    public List<HubManifest> mine() {
        BillingPartner p = access.requirePartner();
        if (p.getVendorBranchId() == null) return List.of();
        Instant now = Instant.now();
        return manifests.findForVendorHub(CompanyContext.requireCompanyId(), p.getVendorBranchId(), now.minus(Duration.ofDays(7)),
                now.minus(Duration.ofDays(60)), PageRequest.of(0, 50)).stream().map(this::view).toList();
    }

    @Transactional
    @PreAuthorize(READERS)
    public Detail detail(UUID manifestId) {
        Manifest m = loadAllowed(manifestId);
        List<ExceptionView> ex = exceptionsOf(m);
        Set<String> shortLabels = ex.stream().filter(e -> e.kind() == BoxExceptionKind.SHORT).map(ExceptionView::label)
                .collect(java.util.stream.Collectors.toSet());
        List<ExpectedBox> expected = new ArrayList<>();
        for (Map.Entry<Shipment, List<ShipmentBox>> e : expected(m).entrySet()) {
            for (ShipmentBox b : e.getValue()) {
                expected.add(new ExpectedBox(b.getLabel(), e.getKey().getShipmentNumber(), b.getBoxNo(),
                        shortLabels.contains(b.getLabel()) ? BoxExceptionKind.SHORT.name() : null));
            }
        }
        return new Detail(view(m), expected, ex);
    }

    /** Recent exceptions across the company (open ones only when asked), newest first. Company admin. */
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<ExceptionView> exceptions(boolean open) {
        UUID companyId = CompanyContext.requireCompanyId();
        Map<UUID, String> numbers = new java.util.HashMap<>();
        return exceptions.findRecent(companyId, open, PageRequest.of(0, 200)).stream()
                .map(e -> toView(e, numbers.computeIfAbsent(e.getManifestId(),
                        id -> manifests.findByIdWithinCompany(id, companyId).map(Manifest::getManifestNumber).orElse("?"))))
                .toList();
    }

    // ---------------------------------------------------------------- writing

    /**
     * Checks the manifest in with the labels scanned at the hub. A bare shipment number counts as its only box. Once
     * per manifest; at least one label.
     */
    @Transactional
    @PreAuthorize(READERS)
    public Receipt receive(UUID manifestId, List<String> scanned) {
        Manifest m = loadAllowed(manifestId);
        if (m.getHubReceivedAt() != null) {
            throw new BusinessRuleException("Manifest %s was already checked in at the hub.".formatted(m.getManifestNumber()));
        }
        Set<String> labels = new LinkedHashSet<>();
        if (scanned != null) scanned.stream().map(HubReceiptService::clean).filter(x -> !x.isEmpty()).forEach(labels::add);
        if (labels.isEmpty()) throw new BusinessRuleException("Scan at least one box.");
        if (labels.size() > 5000) throw new BusinessRuleException("Scan at most 5,000 boxes at a time.");

        Map<String, ShipmentBox> expected = new LinkedHashMap<>();
        Map<String, String> onlyBoxOf = new java.util.HashMap<>(); // shipment number -> its single box label
        expected(m).forEach((s, bs) -> {
            bs.forEach(b -> expected.put(clean(b.getLabel()), b));
            if (bs.size() == 1 && s.getShipmentNumber() != null) onlyBoxOf.put(clean(s.getShipmentNumber()), clean(bs.get(0).getLabel()));
        });
        Set<String> got = new LinkedHashSet<>();
        List<String> excess = new ArrayList<>();
        for (String l : labels) {
            String label = expected.containsKey(l) ? l : onlyBoxOf.getOrDefault(l, l);
            if (expected.containsKey(label)) got.add(label);
            else excess.add(l);
        }
        List<String> shortL = expected.keySet().stream().filter(l -> !got.contains(l)).toList();

        UUID companyId = CompanyContext.requireCompanyId();
        for (String l : shortL) {
            ShipmentBox b = expected.get(l);
            save(m, BoxExceptionKind.SHORT, b.getLabel(), b.getId(), b.getShipmentId());
        }
        for (String l : excess) {
            Optional<ShipmentBox> b = boxes.findActiveByLabel(companyId, l);
            save(m, BoxExceptionKind.EXCESS, l, b.map(ShipmentBox::getId).orElse(null), b.map(ShipmentBox::getShipmentId).orElse(null));
        }
        manifestService.markHubReceived(m.getId(), SecurityUtils.requireCurrentUser().userId());
        audit.record(AuditAction.MANIFEST_HUB_RECEIVED, "Manifest", m.getId(), Map.of("manifestNumber", m.getManifestNumber(),
                "expected", expected.size(), "received", got.size(), "short", shortL.size(), "excess", excess.size()));
        return new Receipt(expected.size(), got.size(), shortL.stream().map(l -> expected.get(l).getLabel()).toList(), excess);
    }

    /** Closes an exception with what was done (found later, noted, charged back...). Company admin. */
    @Transactional
    @PreAuthorize(ADMIN)
    public ExceptionView resolve(UUID exceptionId, String resolution) {
        UUID companyId = CompanyContext.requireCompanyId();
        ManifestBoxException e = exceptions.findWithinCompany(exceptionId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Box exception", exceptionId));
        if (e.getResolvedAt() != null) throw new BusinessRuleException("This exception is already resolved.");
        String r = resolution == null ? "" : resolution.trim();
        if (r.isEmpty()) throw new BusinessRuleException("Say how it was resolved.");
        if (r.length() > 300) throw new BusinessRuleException("Keep the resolution to 300 characters.");
        e.setResolvedAt(Instant.now());
        e.setResolvedBy(SecurityUtils.requireCurrentUser().userId());
        e.setResolution(r);
        exceptions.save(e);
        audit.record(AuditAction.MANIFEST_BOX_EXCEPTION_RESOLVED, "ManifestBoxException", e.getId(),
                Map.of("label", e.getLabel(), "kind", e.getKind().name()));
        return toView(e, manifests.findByIdWithinCompany(e.getManifestId(), companyId).map(Manifest::getManifestNumber).orElse("?"));
    }

    // ---------------------------------------------------------------- helpers

    /** The upper-cased label without spaces: scanners and typing differ only in these. */
    static String clean(String s) {
        return s == null ? "" : s.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    private void save(Manifest m, BoxExceptionKind kind, String label, UUID boxId, UUID shipmentId) {
        ManifestBoxException e = new ManifestBoxException();
        e.setManifestId(m.getId());
        e.setKind(kind);
        e.setLabel(label.length() > 80 ? label.substring(0, 80) : label);
        e.setBoxId(boxId);
        e.setShipmentId(shipmentId);
        exceptions.save(e);
    }

    private Manifest loadAllowed(UUID manifestId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Manifest m = manifests.findByIdWithinCompany(manifestId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Manifest", manifestId));
        if (SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN)) return m;
        UUID branch = access.callerPartner().map(BillingPartner::getVendorBranchId).orElse(null);
        if (branch == null || !(branch.equals(m.getVendorBranchId()) || branch.equals(m.getDeliveryBranchId()))) {
            throw new ForbiddenException("This manifest is not coming to your hub.");
        }
        return m;
    }

    /** The manifest's shipments, each with its active boxes, by shipment number. */
    private Map<Shipment, List<ShipmentBox>> expected(Manifest m) {
        Map<Shipment, List<ShipmentBox>> out = new LinkedHashMap<>();
        shipments.findAllByCompanyIdAndManifestIdIn(CompanyContext.requireCompanyId(), List.of(m.getId())).stream()
                .sorted(Comparator.comparing(Shipment::getShipmentNumber, Comparator.nullsLast(Comparator.naturalOrder())))
                .forEach(s -> out.put(s, boxService.ensure(s.getId()).stream()
                        .filter(b -> b.getStatus() == ShipmentBoxStatus.ACTIVE).toList()));
        return out;
    }

    private List<ExceptionView> exceptionsOf(Manifest m) {
        return exceptions.findByManifest(CompanyContext.requireCompanyId(), m.getId()).stream()
                .map(e -> toView(e, m.getManifestNumber())).toList();
    }

    private HubManifest view(Manifest m) {
        UUID companyId = CompanyContext.requireCompanyId();
        Map<Shipment, List<ShipmentBox>> exp = expected(m);
        List<ManifestBoxException> ex = exceptions.findByManifest(companyId, m.getId());
        String from = branches.findByIdWithinCompany(m.getBookingBranchId(), companyId).map(Branch::getBranchName).orElse(null);
        String co = m.getCoLoaderId() == null ? null : coLoaders.findById(m.getCoLoaderId())
                .filter(c -> companyId.equals(c.getCompanyId())).map(CoLoader::getName).orElse(null);
        return new HubManifest(m.getId(), m.getManifestNumber(), m.stage(), from, co, m.getForwardingNumber(), m.getSealNumber(),
                m.getTransportMode() == null ? null : m.getTransportMode().name(), m.getDispatchedAt(), exp.size(),
                exp.values().stream().mapToInt(List::size).sum(), m.getHubReceivedAt(),
                ex.stream().filter(e -> e.getKind() == BoxExceptionKind.SHORT).count(),
                ex.stream().filter(e -> e.getKind() == BoxExceptionKind.EXCESS).count());
    }

    private static ExceptionView toView(ManifestBoxException e, String manifestNumber) {
        return new ExceptionView(e.getId(), e.getManifestId(), manifestNumber, e.getKind(), e.getLabel(), e.getCreatedAt(),
                e.getResolvedAt(), e.getResolution());
    }
}
