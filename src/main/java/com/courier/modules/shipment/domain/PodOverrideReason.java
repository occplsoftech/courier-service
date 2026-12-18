package com.courier.modules.shipment.domain;

/**
 * Why office staff closed a delivery person's shipment without an app-captured POD (V209).
 * {@link #OTHER} needs a note.
 */
public enum PodOverrideReason {
    PHONE_BROKEN,
    UPLOAD_FAILED,
    /** The courier partner (co-loader or forwarding courier) delivered it; its tracking, e.g. Shipway, is the proof. */
    COURIER_PARTNER,
    OTHER
}
