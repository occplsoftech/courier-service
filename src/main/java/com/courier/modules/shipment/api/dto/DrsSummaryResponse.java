package com.courier.modules.shipment.api.dto;

import java.time.LocalDate;
import java.util.UUID;

public record DrsSummaryResponse(
        UUID deliveryUserId, UUID deliveryBranchId, LocalDate runDate,
        String drsNumber, int shipmentCount, int deliveredCount, int pendingCount,
        UUID coLoaderId, int failedCount,
        /** The vendor (Pickup-Delivery Partner branch) who takes the run out, null when none. */
        UUID vendorBranchId,
        /** The delivery boy made this DRS himself in the app (Make my DRS): staff show it as "Self DRS". */
        boolean selfMade,
        /** Self DRS "Verify & Print" (V262): the staff user who checked and printed it, their name, and when; null until then. */
        UUID verifiedBy, String verifiedByName, java.time.Instant verifiedAt
) {
    public DrsSummaryResponse(UUID deliveryUserId, UUID deliveryBranchId, LocalDate runDate,
                              String drsNumber, int shipmentCount, int deliveredCount, int pendingCount,
                              UUID coLoaderId) {
        this(deliveryUserId, deliveryBranchId, runDate, drsNumber, shipmentCount, deliveredCount, pendingCount,
                coLoaderId, 0, null, false, null, null, null);
    }
}
