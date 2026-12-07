package com.courier.modules.shipment.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record OutForDeliveryRequest(
        @NotEmpty List<UUID> shipmentIds,
        /** The staff delivery boy; or leave it out and give coLoaderId or vendorBranchId. Exactly one of the three. */
        UUID deliveryUserId,
        /** Optional — the delivery boy's own vehicle for this run. Validated active here
         *  (the controller, not ShipmentService — see its class doc for why). */
        UUID vehicleId,
        @DecimalMin(value = "0") BigDecimal fuelCost,
        @DecimalMin(value = "0") BigDecimal deliveryCharge,
        /** A co-loader (Masters → Co-Loaders) delivers it instead of a staff delivery boy. */
        UUID coLoaderId,
        /** "With Forwarder No.": shipment id → the co-loader's own number for it (max 60), saved on the shipment and
         *  printed on the DRS. Optional; shipments left out keep theirs. */
        java.util.Map<UUID, String> forwarderNumbers,
        /** A vendor (active Pickup-Delivery Partner branch) takes it out. Recorded on the DRS only: the delivery branch,
         *  its commission and the vendor's own earnings do not change. */
        UUID vendorBranchId
) {
    public OutForDeliveryRequest(List<UUID> shipmentIds, UUID deliveryUserId, UUID vehicleId, BigDecimal fuelCost, BigDecimal deliveryCharge) {
        this(shipmentIds, deliveryUserId, vehicleId, fuelCost, deliveryCharge, null, null, null);
    }

    public OutForDeliveryRequest(List<UUID> shipmentIds, UUID deliveryUserId, UUID vehicleId, BigDecimal fuelCost,
                                 BigDecimal deliveryCharge, UUID coLoaderId) {
        this(shipmentIds, deliveryUserId, vehicleId, fuelCost, deliveryCharge, coLoaderId, null, null);
    }
}
