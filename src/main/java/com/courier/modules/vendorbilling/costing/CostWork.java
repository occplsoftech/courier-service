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
 * @param cardDate     the day whose card prices it: the event date, except an RTO (the day the return started)
 * @param provisional  priced but not billable yet (an RTO the booking branch has not scanned in)
 */
public record CostWork(CostSourceType source, UUID sourceId, Leg leg, PartnerRole role, UUID vendorBranchId, UUID coLoaderId,
                       LocalDate eventDate, UUID manifestId, String manifestRef, List<Shipment> shipments, String destPincode,
                       String originPincode, LocalDate cardDate, boolean provisional) {

    public CostWork {
        shipments = List.copyOf(shipments);
        if (cardDate == null) cardDate = eventDate;
    }

    /** Work priced with the card of its own day and billable at once. */
    public CostWork(CostSourceType source, UUID sourceId, Leg leg, PartnerRole role, UUID vendorBranchId, UUID coLoaderId,
                    LocalDate eventDate, UUID manifestId, String manifestRef, List<Shipment> shipments, String destPincode,
                    String originPincode) {
        this(source, sourceId, leg, role, vendorBranchId, coLoaderId, eventDate, manifestId, manifestRef, shipments, destPincode,
                originPincode, eventDate, false);
    }
}
