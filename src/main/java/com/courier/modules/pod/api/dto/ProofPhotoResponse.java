package com.courier.modules.pod.api.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One optional proof photo of a delivery attempt. {@code url} is a signed link; location fields are null when
 *  {@code locationAvailable} is false. {@code uploadedAt} is when the server stored it; {@code currentAttempt} is true when it was stored after the current dispatch. */
public record ProofPhotoResponse(
        UUID id,
        String url,
        Instant capturedAt,
        BigDecimal latitude,
        BigDecimal longitude,
        Integer accuracyM,
        Boolean locationAvailable,
        Instant uploadedAt,
        boolean currentAttempt) {
}
