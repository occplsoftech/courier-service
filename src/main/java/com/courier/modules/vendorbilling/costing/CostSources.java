package com.courier.modules.vendorbilling.costing;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.pickup.domain.PickupRequest;
import com.courier.modules.pickup.domain.PickupRequestRepository;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.modules.vendorbilling.domain.Leg;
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
 *   <li><b>Delivery</b>: last mile, by the vendor branch or co-loader on the shipment's DRS, else the delivery branch when
 *       it is a Pickup-Delivery Partner (as PDP billing pays today).</li>
 *   <li><b>Pickup</b> by a Pickup-Delivery Partner (not a self drop), once its shipment is booked: first mile, to the
 *       pickup pincode.</li>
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

    public Optional<CostWork> load(CostSourceType type, UUID sourceId) {
        return switch (type) {
            case MANIFEST_DISPATCH -> manifest(sourceId);
            case DELIVERY -> delivery(sourceId);
            case PICKUP -> pickup(sourceId);
        };
    }

    private Optional<CostWork> manifest(UUID id) {
        UUID companyId = CompanyContext.requireCompanyId();
        Manifest m = manifests.findByIdWithinCompany(id, companyId).orElse(null);
        if (m == null || m.getCoLoaderId() == null || m.getDispatchedAt() == null) return Optional.empty();
        List<Shipment> on = shipments.findAllByCompanyIdAndManifestIdIn(companyId, List.of(id)).stream()
                .sorted(Comparator.comparing(Shipment::getShipmentNumber, Comparator.nullsLast(Comparator.naturalOrder()))).toList();
        if (on.isEmpty()) return Optional.empty();
        String dest = postalCode(m.getDeliveryBranchId()).orElse(on.get(0).getDeliveryPincode());
        String ref = m.getForwardingNumber() == null || m.getForwardingNumber().isBlank()
                ? m.getManifestNumber() : m.getManifestNumber() + " / LR " + m.getForwardingNumber().trim();
        return Optional.of(new CostWork(CostSourceType.MANIFEST_DISPATCH, id, Leg.LINEHAUL, PartnerRole.CO_LOADER, null,
                m.getCoLoaderId(), day(m.getDispatchedAt()), id, ref, on, dest, postalCode(m.getBookingBranchId()).orElse(null)));
    }

    private Optional<CostWork> delivery(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Shipment s = shipments.findByIdWithinCompany(shipmentId, companyId).orElse(null);
        if (s == null) return Optional.empty();
        DeliveryAssignment a = assignments.findByShipmentIdWithinCompany(shipmentId, companyId).orElse(null);
        UUID vendor = a == null ? null : a.getVendorBranchId();
        UUID coLoader = a == null ? null : a.getCoLoaderId();
        if (vendor == null && coLoader == null && isPdp(s.getDeliveryBranchId())) vendor = s.getDeliveryBranchId();
        if (vendor == null && coLoader == null) return Optional.empty();
        Instant at = a != null && a.getDeliveredAt() != null ? a.getDeliveredAt() : Instant.now();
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
        return Optional.of(new CostWork(CostSourceType.PICKUP, pickupId, Leg.FIRST_MILE, PartnerRole.VENDOR, p.getPdpBranchId(),
                null, day(p.getPickedUpAt() != null ? p.getPickedUpAt() : Instant.now()), null, null, List.of(s), pin, null));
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
