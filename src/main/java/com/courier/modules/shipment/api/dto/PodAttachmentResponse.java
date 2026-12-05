package com.courier.modules.shipment.api.dto;

import java.time.Instant;
import java.util.UUID;

/** One POD or proof file office staff attached to a shipment. {@code type} is POD or PROOF; {@code url} is a signed link. */
public record PodAttachmentResponse(
        UUID id,
        String type,
        String url,
        boolean pdf,
        Instant uploadedAt,
        UUID uploadedBy,
        String uploadedByName) {
}
