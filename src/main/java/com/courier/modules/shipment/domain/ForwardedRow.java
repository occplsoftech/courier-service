package com.courier.modules.shipment.domain;

import java.util.UUID;

/**
 * One shipment out for delivery on an open DRS row with a forwarding number: what the Shipway job tracks. The row is
 * handed either to a co-loader ({@code coLoaderId}) or to a delivery user named after the courier ({@code deliveryUserId},
 * coLoaderId null). {@code receiverPhone} is carried for completeness only; it is never sent to Shipway.
 */
public record ForwardedRow(UUID shipmentId, String shipmentNumber, String forwarderNumber, UUID coLoaderId,
                           UUID deliveryUserId, UUID deliveryBranchId, String drsNumber, String receiverName,
                           String receiverPhone) {

    /** A co-loader row. */
    public ForwardedRow(UUID shipmentId, String shipmentNumber, String forwarderNumber, UUID coLoaderId,
                        UUID deliveryBranchId, String drsNumber, String receiverName, String receiverPhone) {
        this(shipmentId, shipmentNumber, forwarderNumber, coLoaderId, null, deliveryBranchId, drsNumber, receiverName,
                receiverPhone);
    }
}
