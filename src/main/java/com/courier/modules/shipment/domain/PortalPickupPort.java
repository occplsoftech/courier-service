package com.courier.modules.shipment.domain;

import java.util.Optional;
import java.util.UUID;

/**
 * Customer portal bookings that are still only a pickup request: no branch could issue the shipment when the customer
 * booked. Implemented by the customer portal.
 */
public interface PortalPickupPort {

    /** Exactly one is set: the number of the shipment now issued, or why it could not be. */
    record Issued(String shipmentNumber, String reason) {
    }

    /**
     * Issues the shipment of the open pickup request carrying this shipment number or pickup number, at {@code branchId}:
     * the branch the pickup belongs to, or, for a pickup no branch owns, the branch that has the parcel (as at a self drop).
     * Safe to repeat. Empty when no such pickup request is waiting for a shipment.
     */
    Optional<Issued> issueAt(UUID companyId, String number, UUID branchId);
}
