package com.courier.modules.manifest.api.dto;

import com.courier.modules.manifest.domain.DeliveryMode;
import com.courier.modules.manifest.domain.ManifestStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Schema(name = "ManifestResponse")
public record ManifestResponse(
        UUID id, String manifestNumber, UUID bookingBranchId, UUID deliveryBranchId, DeliveryMode deliveryMode,
        String destinationCity,
        UUID vehicleId, UUID driverUserId, ManifestStatus status,
        Instant dispatchedAt, Instant departureTime, Instant completedAt, String remarks,
        BigDecimal fuelCost, BigDecimal driverAdvance, BigDecimal tollAmount, BigDecimal otherAmount,
        Instant createdAt, Instant updatedAt, Long version,
        int shipmentCount, BigDecimal totalWeight, int totalPackages,
        UUID coLoaderId, String forwardingNumber, Integer bagsCount,
        /** The vendor (Pickup-Delivery Partner branch) named on the manifest; null for none. */
        UUID vendorBranchId,
        /** Forwarding (phase 8): seal, transport mode, vendor pickup from our office, vendor hub check-in, and the stage
         *  DRAFT, IN_TRANSIT, RECEIVED_AT_HUB or COMPLETED. */
        String sealNumber, com.courier.modules.manifest.domain.TransportMode transportMode, Instant vendorPickupAt,
        Instant hubReceivedAt, String stage
) {
}
