package com.courier.modules.shipment.api.dto;

import java.time.LocalDate;
import java.util.UUID;

public record DrsSummaryResponse(
        UUID deliveryUserId, UUID deliveryBranchId, LocalDate runDate,
        String drsNumber, int shipmentCount, int deliveredCount, int pendingCount,
        UUID coLoaderId, int failedCount,
        /** The vendor (Pickup-Delivery Partner branch) who takes the run out, null when none. */
        UUID vendorBranchId
) {
    public DrsSummaryResponse(UUID deliveryUserId, UUID deliveryBranchId, LocalDate runDate,
                              String drsNumber, int shipmentCount, int deliveredCount, int pendingCount,
                              UUID coLoaderId) {
        this(deliveryUserId, deliveryBranchId, runDate, drsNumber, shipmentCount, deliveredCount, pendingCount,
                coLoaderId, 0, null);
    }
}
