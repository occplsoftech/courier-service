package com.courier.modules.shipment.domain;

import java.util.UUID;

/**
 * One shipment out for delivery with a co-loader on an open DRS row, with the co-loader's forwarding number: what the Shipway
 * job tracks. {@code receiverPhone} is carried for completeness only; it is never sent to Shipway.
 */
public record ForwardedRow(UUID shipmentId, String shipmentNumber, String forwarderNumber, UUID coLoaderId,
                           UUID deliveryBranchId, String drsNumber, String receiverName, String receiverPhone) {
}
