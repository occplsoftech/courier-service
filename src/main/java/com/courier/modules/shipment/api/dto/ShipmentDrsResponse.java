package com.courier.modules.shipment.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Schema(name = "ShipmentDrsResponse",
        description = "The DRS (delivery run) this one shipment is on — read from its DeliveryAssignment row")
public record ShipmentDrsResponse(
        String drsNumber, UUID deliveryBranchId, UUID deliveryUserId, UUID vehicleId,
        BigDecimal fuelCost, BigDecimal deliveryCharge, String status,
        Instant assignedAt, Instant deliveredAt, String receiverName, String deliveryRemarks,
        @Schema(description = "Who has the run, by name: the delivery user, co-loader or vendor; null when none is named")
        String deliveryPerson,
        @Schema(description = "The delivery user on the run, by name") String deliveryUserName,
        @Schema(description = "The co-loader on the run, by name") String coLoaderName,
        @Schema(description = "The vendor on the run, by name") String vendorName,
        @Schema(description = "The outside courier's status, place and scans from Shipway; null when it is not tracked there")
        com.courier.modules.shipment.domain.PartnerTracking courierTracking
) {
}
