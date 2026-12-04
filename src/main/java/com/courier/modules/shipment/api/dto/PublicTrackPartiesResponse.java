package com.courier.modules.shipment.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Sender and receiver (name, address, phone) and where the shipment is now, shown on the public tracking page to
 * anyone tracking the shipment — no phone check.
 */
@Schema(name = "PublicTrackPartiesResponse")
public record PublicTrackPartiesResponse(
        String senderName,
        String senderAddress,
        String senderContact,
        String receiverName,
        String receiverAddress,
        String receiverContact,
        String currentLocation
) {
}
