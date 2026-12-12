package com.courier.modules.vendorbilling.costing;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.manifest.domain.CoLoader;
import com.courier.modules.manifest.domain.CoLoaderRepository;
import com.courier.modules.pdp.domain.PdpEarning;
import com.courier.modules.pdp.domain.PdpEarningRepository;
import com.courier.modules.pdp.domain.PdpEarningType;
import com.courier.modules.shipment.domain.ShipmentBox;
import com.courier.modules.shipment.domain.ShipmentBoxRepository;
import com.courier.modules.vendorbilling.domain.BillingPartnerRepository;
import com.courier.modules.vendorbilling.domain.CostLine;
import com.courier.modules.vendorbilling.domain.CostLineBox;
import com.courier.modules.vendorbilling.domain.CostLineBoxRepository;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.modules.vendorbilling.domain.CostLineStatus;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reading cost lines (company admin): the list with totals, one line with its boxes and working, and the PDP comparison. */
@Service
@RequiredArgsConstructor
public class CostLineQueryService {

    static final String ADMIN = "hasRole('COMPANY_ADMIN')";

    private final CostLineRepository lines;
    private final CostLineBoxRepository lineBoxes;
    private final ShipmentBoxRepository boxes;
    private final BillingPartnerRepository partners;
    private final BranchRepository branches;
    private final CoLoaderRepository coLoaders;
    private final PdpEarningRepository pdpEarnings;
    private final com.courier.modules.vendorbilling.portal.PartnerPortalAccess portal;

    public record Filter(UUID partnerId, Leg leg, CostLineStatus status, LocalDate from, LocalDate to, String q) {
    }

    /** What a line is, with names for people. {@code pdpAmount}: the PDP earning for the same work (parallel run). */
    public record LineView(UUID id, UUID partnerId, String partnerName, String doneBy, String role, Leg leg, String source,
                           String unitType, String unitRef, LocalDate eventDate, CostLineStatus status, String reason,
                           Integer cardVersion, UUID cardId, String laneLabel, String basis, BigDecimal billedKg, Integer boxes,
                           BigDecimal freight, BigDecimal addonsTotal, BigDecimal taxable, String gstType, BigDecimal gstRate,
                           BigDecimal gstAmount, BigDecimal payable, BigDecimal pdpAmount, String pdpStatus, boolean open,
                           Integer fixedLrs, Integer fixedDays) {
    }

    public record StatusTotal(CostLineStatus status, long lines, BigDecimal taxable, BigDecimal gst) {
    }

    public record SearchResult(Page<LineView> page, List<StatusTotal> totals) {
    }

    public record BoxView(String label, String shipmentNumber, BigDecimal billedKg, BigDecimal amount, boolean live) {
    }

    public record Detail(LineView line, List<String> working, String addonsJson, List<BoxView> boxes) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public SearchResult search(Filter f, Pageable page) {
        UUID companyId = CompanyContext.requireCompanyId();
        LocalDate to = f.to() != null ? f.to() : LocalDate.now(CostSources.INDIA);
        LocalDate from = f.from() != null ? f.from() : to.withDayOfMonth(1);
        if (from.isAfter(to)) throw new BusinessRuleException("The start date is after the end date.");
        String q = f.q() == null || f.q().isBlank() ? null : "%" + f.q().trim().toLowerCase(Locale.ROOT) + "%";
        Page<CostLine> p = lines.search(companyId, f.partnerId(), f.leg(), f.status(), from, to, q, page);
        Names names = names(p.getContent());
        List<StatusTotal> totals = lines.totals(companyId, f.partnerId(), f.leg(), from, to, q).stream()
                .map(r -> new StatusTotal((CostLineStatus) r[0], ((Number) r[1]).longValue(), (BigDecimal) r[2], (BigDecimal) r[3]))
                .toList();
        return new SearchResult(p.map(l -> view(l, names)), totals);
    }

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public Detail get(UUID id) {
        UUID companyId = CompanyContext.requireCompanyId();
        CostLine l = lines.findWithinCompany(id, companyId).orElseThrow(() -> new ResourceNotFoundException("CostLine", id));
        List<CostLineBox> links = lineBoxes.findByLine(companyId, id);
        Map<UUID, ShipmentBox> byId = boxes.findAllById(links.stream().map(CostLineBox::getBoxId).toList()).stream()
                .collect(Collectors.toMap(ShipmentBox::getId, Function.identity()));
        List<BoxView> bv = links.stream().map(b -> {
            ShipmentBox sb = byId.get(b.getBoxId());
            String label = sb == null ? "?" : sb.getLabel();
            String awb = label.contains("-") ? label.substring(0, label.lastIndexOf('-')) : label;
            return new BoxView(label, awb, b.getBilledKg(), b.getAmount(), Objects.equals(b.getLive(), 1));
        }).sorted(Comparator.comparing(BoxView::label)).toList();
        List<String> working = l.getWorking() == null ? List.of() : Arrays.asList(l.getWorking().split("\n"));
        return new Detail(view(l, names(List.of(l))), working, l.getAddonsJson(), bv);
    }

    // ---------------------------------------------------------------- partner portal (phase 7)

    /** The caller's own partner's lines, without our PDP figures. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public SearchResult searchForPartner(Filter f, Pageable page) {
        UUID partnerId = portal.requirePartner().getId();
        SearchResult r = search(new Filter(partnerId, f.leg(), f.status(), f.from(), f.to(), f.q()), page);
        return new SearchResult(r.page().map(CostLineQueryService::forPartner), r.totals());
    }

    /** One of the caller's own partner's lines, with its working. */
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public Detail getForPartner(UUID id) {
        UUID partnerId = portal.requirePartner().getId();
        Detail d = get(id);
        if (!partnerId.equals(d.line().partnerId())) throw new ResourceNotFoundException("CostLine", id);
        return new Detail(forPartner(d.line()), d.working(), d.addonsJson(), d.boxes());
    }

    private static LineView forPartner(LineView v) {
        return new LineView(v.id(), v.partnerId(), v.partnerName(), v.doneBy(), v.role(), v.leg(), v.source(), v.unitType(),
                v.unitRef(), v.eventDate(), v.status(), v.reason(), v.cardVersion(), v.cardId(), v.laneLabel(), v.basis(),
                v.billedKg(), v.boxes(), v.freight(), v.addonsTotal(), v.taxable(), v.gstType(), v.gstRate(), v.gstAmount(),
                v.payable(), null, null, v.open(), v.fixedLrs(), v.fixedDays());
    }

    // ----------------------------------------------------------------

    private record Names(Map<UUID, String> partners, Map<UUID, String> branches, Map<UUID, String> coLoaders) {
    }

    private Names names(Collection<CostLine> ls) {
        UUID companyId = CompanyContext.requireCompanyId();
        Map<UUID, String> p = new HashMap<>();
        Map<UUID, String> b = new HashMap<>();
        Map<UUID, String> c = new HashMap<>();
        if (ls.stream().anyMatch(l -> l.getPartnerId() != null)) {
            partners.findAllInCompany(companyId).forEach(x -> p.put(x.getId(), x.getName()));
        }
        for (CostLine l : ls) {
            if (l.getVendorBranchId() != null) b.computeIfAbsent(l.getVendorBranchId(), id -> branches.findByIdWithinCompany(id, companyId)
                    .map(Branch::getBranchName).orElse("Branch"));
            if (l.getCoLoaderId() != null) c.computeIfAbsent(l.getCoLoaderId(), id -> coLoaders.findWithinCompany(id, companyId)
                    .map(CoLoader::getName).orElse("Co-loader"));
        }
        return new Names(p, b, c);
    }

    private LineView view(CostLine l, Names n) {
        String doneBy = l.getVendorBranchId() != null ? n.branches().get(l.getVendorBranchId()) : n.coLoaders().get(l.getCoLoaderId());
        // RCM GST is ours to pay to the government, never the partner's: payable is taxable + GST only when charged forward.
        BigDecimal payable = l.getTaxable() == null ? null
                : "FORWARD".equals(name(l.getGstType())) ? l.getTaxable().add(nz(l.getGstAmount())) : l.getTaxable();
        Optional<PdpEarning> pdp = pdpFor(l);
        return new LineView(l.getId(), l.getPartnerId(), l.getPartnerId() == null ? null : n.partners().get(l.getPartnerId()),
                doneBy, l.getPartnerRole().name(), l.getLeg(), l.getSourceType().name(), l.getUnitType().name(), l.getUnitRef(),
                l.getEventDate(), l.getStatus(), l.getReason(), l.getCardVersion(), l.getCardId(), l.getLaneLabel(),
                name(l.getBasis()), l.getBilledKg(), l.getBoxes(), l.getFreight(), l.getAddonsTotal(), l.getTaxable(),
                name(l.getGstType()), l.getGstRate(), l.getGstAmount(), payable,
                pdp.map(PdpEarning::getTotalAmount).orElse(null), pdp.map(e -> e.getStatus().name()).orElse(null), l.isOpen(),
                l.getFixedLrs(), l.getFixedDays());
    }

    /** The PDP earning for the same pickup or delivery, while both run side by side. */
    private Optional<PdpEarning> pdpFor(CostLine l) {
        if (l.getVendorBranchId() == null) return Optional.empty();
        if (l.getSourceType() == CostSourceType.DELIVERY) {
            return pdpEarnings.findBySource(l.getCompanyId(), PdpEarningType.DELIVERY, l.getSourceId());
        }
        if (l.getSourceType() == CostSourceType.PICKUP) {
            return pdpEarnings.findBySource(l.getCompanyId(), PdpEarningType.PICKUP, l.getSourceId());
        }
        return Optional.empty();
    }

    private static String name(Enum<?> e) {
        return e == null ? null : e.name();
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
