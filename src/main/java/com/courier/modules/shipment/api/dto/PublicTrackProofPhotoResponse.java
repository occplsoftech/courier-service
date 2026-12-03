package com.courier.modules.shipment.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** One delivery proof photo on the public tracking page: a short-lived presigned link and when it was taken. */
@Schema(name = "PublicTrackProofPhotoResponse")
public record PublicTrackProofPhotoResponse(
        String url,
        Instant capturedAt
) {
}
