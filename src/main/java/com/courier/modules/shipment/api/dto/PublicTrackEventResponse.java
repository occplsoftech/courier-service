package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.domain.DeliveryJourney;
import com.courier.modules.shipment.domain.ShipmentStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** One entry of a public tracking timeline — status, timestamp and what kind of step it was; no branch,
 *  vehicle, user or staff remark (those are internal operational detail, not something an
 *  unauthenticated caller should see). See {@link PublicTrackResponse}. */
@Schema(name = "PublicTrackEventResponse", description = "One entry of a shipment's public tracking timeline")
public record PublicTrackEventResponse(
        ShipmentStatus status,
        Instant changedAt,
        @Schema(description = "UNDELIVERED, REATTEMPT, RTO_STARTED, RTO_MOVING, RTO_RECEIVED or RETURNED; null for an ordinary step")
        DeliveryJourney.Kind step,
        @Schema(description = "The step in words, e.g. \"Undelivered (attempt 1)\"; null: use the status's own label")
        String title,
        @Schema(description = "Why a delivery attempt failed (one of the fixed reasons), or null")
        String reason) {

    public PublicTrackEventResponse(ShipmentStatus status, Instant changedAt) {
        this(status, changedAt, null, null, null);
    }

    public static PublicTrackEventResponse of(ShipmentStatus status, Instant changedAt, DeliveryJourney.Step s) {
        return s == null ? new PublicTrackEventResponse(status, changedAt)
                : new PublicTrackEventResponse(status, changedAt, s.kind(), s.title(), s.reason());
    }

    /** Out with a co-loader or vendor: "In transit" to the customer, and "again" after a failed attempt. */
    PublicTrackEventResponse inTransit() {
        return new PublicTrackEventResponse(ShipmentStatus.DISPATCHED, changedAt, step,
                title == null ? null : title.replace("Out for delivery again", "In transit again"), reason);
    }
}
