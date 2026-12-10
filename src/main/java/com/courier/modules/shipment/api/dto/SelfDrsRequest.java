package com.courier.modules.shipment.api.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/** "Make my DRS": the shipments a delivery boy takes out himself, and his vehicle if he gives one. */
public record SelfDrsRequest(@NotEmpty @Size(max = 100) List<UUID> shipmentIds, UUID vehicleId) {
}
