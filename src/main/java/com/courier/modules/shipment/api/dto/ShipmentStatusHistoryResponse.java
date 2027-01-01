package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.domain.DeliveryJourney;
import com.courier.modules.shipment.domain.ShipmentStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(name = "ShipmentStatusHistoryResponse", description = "One entry of a shipment's status timeline")
public record ShipmentStatusHistoryResponse(
        UUID id, ShipmentStatus status, ShipmentStatus previousStatus,
        String remarks, UUID branchId, UUID manifestId, UUID vehicleId,
        UUID changedBy, Instant changedAt,
        @Schema(description = "UNDELIVERED, REATTEMPT, RTO_STARTED, RTO_MOVING, RTO_RECEIVED or RETURNED; null for an ordinary step")
        DeliveryJourney.Kind step,
        @Schema(description = "The step in words, e.g. \"Undelivered (attempt 1)\"; null: use the status's own label")
        String title,
        @Schema(description = "Where the step's manifest goes: branch, vendor or city; null without a manifest")
        String manifestTo
) {
}
