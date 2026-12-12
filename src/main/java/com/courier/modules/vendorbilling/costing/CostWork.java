package com.courier.modules.vendorbilling.costing;

import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerRole;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One handover to price: who did it (vendor branch or co-loader, and in which role), on which leg and day, for which
 * shipments, and where it went.
 *
 * @param manifestId   set for a manifest dispatch: the shipments may be billed as one manifest LR, and each hop is its own segment
 * @param manifestRef  the manifest number (and the co-loader's LR, if any)
 * @param destPincode  the lane for the whole unit (linehaul: the manifest's destination); null = each shipment's own
 *                     delivery pincode (last mile) or the pickup pincode (first mile, given here)
 * @param originPincode where the work started, for lanes priced from an origin city
 */
public record CostWork(CostSourceType source, UUID sourceId, Leg leg, PartnerRole role, UUID vendorBranchId, UUID coLoaderId,
                       LocalDate eventDate, UUID manifestId, String manifestRef, List<Shipment> shipments, String destPincode,
                       String originPincode) {

    public CostWork {
        shipments = List.copyOf(shipments);
    }
}
