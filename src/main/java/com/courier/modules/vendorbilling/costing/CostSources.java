package com.courier.modules.vendorbilling.costing;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.customerportal.rates.domain.PortalBookingRepository;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.pickup.domain.PickupRequest;
import com.courier.modules.pickup.domain.PickupRequestRepository;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerDeliveryUser;
import com.courier.modules.vendorbilling.domain.PartnerDeliveryUserRepository;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Turns a handover into the work to price, from what is stored (so pricing again later gives the same work):
 * <ul>
 *   <li><b>Manifest dispatch</b> to a co-loader: linehaul, to the manifest's delivery branch (its postal code), else the
 *       first shipment's delivery pincode for a direct-delivery manifest; from the booking branch. A vendor branch on a
 *       manifest without a co-loader is not priced here: the vendor is paid for its delivery.</li>
 *   <li><b>Delivery</b>: last mile, by the vendor branch or co-loader on the shipment's DRS, or the one its delivery user
 *       works for ({@link PartnerDeliveryUser}, from its start day); else the delivery branch when it is a Pickup-Delivery
 *       Partner (as PDP billing pays today).</li>
 *   <li><b>Pickup</b> by a Pickup-Delivery Partner (not a self drop), once its shipment is booked: first mile, to the
 *       pickup pincode; reverse pickup when it is a portal return pickup (collected from the customer's buyer).</li>
 *   <li><b>RTO</b>: the partner holding the parcel when its return to the sender started (the vendor or co-loader on its
 *       DRS, else the Pickup-Delivery Partner branch it was at), to the shipment's delivery pincode, priced with the card of
 *       the day the return started. Provisional until the booking branch scans it in; then billed in that day's month.</li>
 * </ul>
 * Empty when there is nothing to price.
 */
@Component
@RequiredArgsConstructor
public class CostSources {

    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final ManifestRepository manifests;
    private final ShipmentRepository shipments;
    private final DeliveryAssignmentRepository assignments;
    private final PickupRequestRepository pickups;
    private final BranchRepository branches;
    private final ShipmentStatusHistoryRepository history;
    private final PortalBookingRepository portalBookings;
    private final PartnerDeliveryUserRepository partnerUsers;

    /** The provider code of portal bookings carried by our own network (see ReturnPickupLinkListener). */
    private static final String OCCPL_NETWORK = "OCCPL_NETWORK";

    public Optional<CostWork> load(CostSourceType type, UUID sourceId) {
        return switch (type) {
            case MANIFEST_DISPATCH -> manifest(sourceId);
            case DELIVERY -> delivery(sourceId);
            case PICKUP -> pickup(sourceId);
            case RTO -> rto(sourceId);
            case MONTHLY_FIXED -> Optional.empty(); // written monthly by FixedChargeService, not from a handover
        };
    }

    private Optional<CostWork> manifest(UUID id) {
        UUID companyId = CompanyContext.requireCompanyId();
        Manifest m = manifests.findByIdWithinCompany(id, companyId).orElse(null);
        if (m == null || m.getCoLoaderId() == null || m.getDispatchedAt() == null) return Optional.empty();
        return linehaul(m, m.getCoLoaderId(), day(m.getDispatchedAt()));
    }

    private Optional<CostWork> linehaul(Manifest m, UUID coLoaderId, LocalDate on) {
        List<Shipment> carried = onManifest(m);
        if (carried.isEmpty()) return Optional.empty();
        String dest = postalCode(m.getDeliveryBranchId()).orElse(carried.get(0).getDeliveryPincode());
        String ref = m.getForwardingNumber() == null || m.getForwardingNumber().isBlank()
                ? m.getManifestNumber() : m.getManifestNumber() + " / LR " + m.getForwardingNumber().trim();
        return Optional.of(new CostWork(CostSourceType.MANIFEST_DISPATCH, m.getId(), Leg.LINEHAUL, PartnerRole.CO_LOADER, null,
                coLoaderId, on, m.getId(), ref, carried, dest, postalCode(m.getBookingBranchId()).orElse(null)));
    }

    private List<Shipment> onManifest(Manifest m) {
        return shipments.findAllByCompanyIdAndManifestIdIn(CompanyContext.requireCompanyId(), List.of(m.getId())).stream()
                .sorted(Comparator.comparing(Shipment::getShipmentNumber, Comparator.nullsLast(Comparator.naturalOrder()))).toList();
    }

    /**
     * The work a manifest about to leave would make (phase 8: its estimate and close check), priced as of {@code on}:
     * the co-loader's linehaul when it goes with one, and the last mile of each shipment for the manifest's vendor (else
     * its delivery branch when that is a Pickup-Delivery Partner). Empty for an unknown manifest.
     */
    public List<CostWork> forwardingWork(UUID manifestId, UUID coLoaderId, LocalDate on) {
        UUID companyId = CompanyContext.requireCompanyId();
        Manifest m = manifests.findByIdWithinCompany(manifestId, companyId).orElse(null);
        if (m == null) return List.of();
        List<CostWork> work = new java.util.ArrayList<>();
        if (coLoaderId != null) linehaul(m, coLoaderId, on).ifPresent(work::add);
        UUID vendor = m.getVendorBranchId() != null ? m.getVendorBranchId()
                : isPdp(m.getDeliveryBranchId()) ? m.getDeliveryBranchId() : null;
        if (vendor != null) {
            for (Shipment s : onManifest(m)) {
                String origin = s.getPickupPincode() != null ? s.getPickupPincode() : postalCode(s.getBookingBranchId()).orElse(null);
                work.add(new CostWork(CostSourceType.DELIVERY, s.getId(), Leg.LAST_MILE, PartnerRole.VENDOR, vendor, null, on,
                        null, null, List.of(s), null, origin));
            }
        }
        return work;
    }

    private Optional<CostWork> delivery(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Shipment s = shipments.findByIdWithinCompany(shipmentId, companyId).orElse(null);
        if (s == null) return Optional.empty();
        DeliveryAssignment a = assignments.findByShipmentIdWithinCompany(shipmentId, companyId).orElse(null);
        UUID vendor = a == null ? null : a.getVendorBranchId();
        UUID coLoader = a == null ? null : a.getCoLoaderId();
        Instant at = a != null && a.getDeliveredAt() != null ? a.getDeliveredAt() : Instant.now();
        if (vendor == null && coLoader == null) {
            PartnerDeliveryUser u = partnerOf(a, day(at)).orElse(null);
            if (u != null) {
                vendor = u.getVendorBranchId();
                coLoader = u.getCoLoaderId();
            }
        }
        if (vendor == null && coLoader == null && isPdp(s.getDeliveryBranchId())) vendor = s.getDeliveryBranchId();
        if (vendor == null && coLoader == null) return Optional.empty();
        PartnerRole role = vendor != null ? PartnerRole.VENDOR : PartnerRole.CO_LOADER;
        String origin = s.getPickupPincode() != null ? s.getPickupPincode() : postalCode(s.getBookingBranchId()).orElse(null);
        return Optional.of(new CostWork(CostSourceType.DELIVERY, shipmentId, Leg.LAST_MILE, role, vendor,
                vendor != null ? null : coLoader, day(at), null, null, List.of(s), null, origin));
    }

    private Optional<CostWork> pickup(UUID pickupId) {
        UUID companyId = CompanyContext.requireCompanyId();
        PickupRequest p = pickups.findByIdWithinCompany(pickupId, companyId).orElse(null);
        if (p == null || p.isSelfDrop() || p.getPdpBranchId() == null || p.getShipmentId() == null) return Optional.empty();
        Shipment s = shipments.findByIdWithinCompany(p.getShipmentId(), companyId).orElse(null);
        if (s == null) return Optional.empty();
        String pin = p.getPincode() != null ? p.getPincode() : s.getPickupPincode();
        Leg leg = isReturnPickup(s, p) ? Leg.REVERSE_PICKUP : Leg.FIRST_MILE;
        return Optional.of(new CostWork(CostSourceType.PICKUP, pickupId, leg, PartnerRole.VENDOR, p.getPdpBranchId(),
                null, day(p.getPickedUpAt() != null ? p.getPickedUpAt() : Instant.now()), null, null, List.of(s), pin, null));
    }

    /** A portal return pickup: flagged on the shipment, or (when this runs before the flag is set) its portal booking returns another. */
    private boolean isReturnPickup(Shipment s, PickupRequest p) {
        if (s.isReturnPickup()) return true;
        return p.getPickupNo() != null && portalBookings.findByProviderRef(CompanyContext.requireCompanyId(), OCCPL_NETWORK, p.getPickupNo())
                .map(b -> b.getReturnOfBookingId() != null).orElse(false);
    }

    private Optional<CostWork> rto(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Shipment s = shipments.findByIdWithinCompany(shipmentId, companyId).orElse(null);
        if (s == null || !s.isRto() || s.getRtoStartedAt() == null) return Optional.empty();
        List<ShipmentStatusHistory> h = history.findAllByShipmentIdWithinCompany(shipmentId, companyId);
        Holder who = holder(s, h).orElse(null);
        if (who == null) return Optional.empty();
        Optional<Instant> back = receivedBack(s, h);
        LocalDate started = day(s.getRtoStartedAt());
        LocalDate event = back.map(CostSources::day).orElse(started);
        String origin = s.getPickupPincode() != null ? s.getPickupPincode() : postalCode(s.getBookingBranchId()).orElse(null);
        return Optional.of(new CostWork(CostSourceType.RTO, shipmentId, Leg.RTO, who.role(), who.vendor(), who.coLoader(), event,
                null, null, List.of(s), null, origin, started, back.isEmpty()));
    }

    record Holder(PartnerRole role, UUID vendor, UUID coLoader) {
    }

    /**
     * Who held the parcel when the return started: the vendor or co-loader on its DRS (or its delivery user's), else the Pickup-Delivery Partner
     * branch (the DRS's branch, or where the return started). None when it was at one of our own branches.
     */
    Optional<Holder> holder(Shipment s, List<ShipmentStatusHistory> h) {
        UUID companyId = CompanyContext.requireCompanyId();
        DeliveryAssignment a = assignments.findByShipmentIdWithinCompany(s.getId(), companyId).orElse(null);
        if (a != null && a.getVendorBranchId() != null) return Optional.of(new Holder(PartnerRole.VENDOR, a.getVendorBranchId(), null));
        if (a != null && a.getCoLoaderId() != null) return Optional.of(new Holder(PartnerRole.CO_LOADER, null, a.getCoLoaderId()));
        Optional<PartnerDeliveryUser> u = s.getRtoStartedAt() == null ? Optional.empty() : partnerOf(a, day(s.getRtoStartedAt()));
        if (u.isPresent()) {
            return Optional.of(new Holder(u.get().getVendorBranchId() != null ? PartnerRole.VENDOR : PartnerRole.CO_LOADER,
                    u.get().getVendorBranchId(), u.get().getCoLoaderId()));
        }
        UUID at = a != null ? a.getDeliveryBranchId() : h.stream()
                .filter(x -> x.getRemarks() != null && x.getRemarks().startsWith("Return to sender started"))
                .map(ShipmentStatusHistory::getBranchId).filter(java.util.Objects::nonNull).reduce((x, y) -> y).orElse(null);
        if (at == null || at.equals(s.getBookingBranchId()) || !isPdp(at)) return Optional.empty();
        return Optional.of(new Holder(PartnerRole.VENDOR, at, null));
    }

    /** When the returning parcel was scanned in (or handed back) at its booking branch; empty while it is on its way. */
    static Optional<Instant> receivedBack(Shipment s, List<ShipmentStatusHistory> h) {
        return h.stream()
                .filter(x -> x.getChangedAt() != null && !x.getChangedAt().isBefore(s.getRtoStartedAt()))
                .filter(x -> s.getBookingBranchId() != null && s.getBookingBranchId().equals(x.getBranchId()))
                .filter(x -> x.getStatus() == ShipmentStatus.IN_SCAN || x.getStatus() == ShipmentStatus.RETURNED)
                .map(ShipmentStatusHistory::getChangedAt).findFirst();
    }

    /** The partner the DRS's delivery user works for on that day, if any. */
    private Optional<PartnerDeliveryUser> partnerOf(DeliveryAssignment a, LocalDate on) {
        if (a == null || a.getDeliveryUserId() == null) return Optional.empty();
        return partnerUsers.findByUser(CompanyContext.requireCompanyId(), a.getDeliveryUserId())
                .filter(u -> !on.isBefore(u.getFromDate()));
    }

    private Optional<String> postalCode(UUID branchId) {
        if (branchId == null) return Optional.empty();
        return branches.findByIdWithinCompany(branchId, CompanyContext.requireCompanyId()).map(Branch::getPostalCode)
                .filter(c -> !c.isBlank());
    }

    private boolean isPdp(UUID branchId) {
        return branchId != null && branches.findByIdWithinCompany(branchId, CompanyContext.requireCompanyId())
                .map(b -> b.getBranchType() == BranchType.PICKUP_DELIVERY_PARTNER).orElse(false);
    }

    static LocalDate day(Instant at) {
        return at.atZone(INDIA).toLocalDate();
    }
}
