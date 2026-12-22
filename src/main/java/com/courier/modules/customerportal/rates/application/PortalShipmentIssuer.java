package com.courier.modules.customerportal.rates.application;

import com.courier.modules.customerportal.rates.domain.BookingOutcome;
import com.courier.modules.customerportal.rates.domain.BookingRequest;

/**
 * Issues the shipment of an OCCPL Network portal booking that was made as a pickup request only (no branch could number it at
 * booking). Answered by {@code OccplNetworkAdapter}; used by {@link PortalShipmentBackfillService}.
 */
public interface PortalShipmentIssuer {

    /**
     * Issues the shipment for the booking's existing pickup, with the number the pickup reserved (else the branch's), at the
     * branch the pickup pincode is mapped to or the customer's home branch.
     *
     * @return BOOKED with the shipment number (also when the pickup already had a shipment); REJECTED with the reason otherwise,
     *         nothing changed
     */
    BookingOutcome issueForPickup(BookingRequest booking, String pickupNo);

    /** As {@link #issueForPickup(BookingRequest, String)}, at this branch instead (the one that has the parcel). */
    BookingOutcome issueForPickup(BookingRequest booking, String pickupNo, java.util.UUID branchId);
}
