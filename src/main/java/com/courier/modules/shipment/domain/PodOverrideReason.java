package com.courier.modules.shipment.domain;

/**
 * Why office staff closed a delivery person's shipment without an app-captured POD (V208).
 * {@link #OTHER} needs a note.
 */
public enum PodOverrideReason {
    PHONE_BROKEN,
    UPLOAD_FAILED,
    OTHER
}
