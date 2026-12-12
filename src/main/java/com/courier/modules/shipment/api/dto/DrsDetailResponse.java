package com.courier.modules.shipment.api.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record DrsDetailResponse(
        UUID deliveryUserId, UUID deliveryBranchId, LocalDate runDate,
        String drsNumber, List<DrsShipmentRowResponse> shipments,
        /** The run's vehicle, when one was given at DRS time. */
        UUID vehicleId,
        /** The delivery boy made this DRS himself in the app (Make my DRS): staff show it as "Self DRS". */
        boolean selfMade,
        /** Self DRS "Verify & Print" (V259): the staff user who checked and printed it, their name, and when; null until then. */
        UUID verifiedBy, String verifiedByName, java.time.Instant verifiedAt
) {
}
