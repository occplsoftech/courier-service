package com.courier.modules.shipment.application;

/** {@code @PreAuthorize} suffix for the calls that make up one delivery in the app. */
public final class DeliveryAccess {

    /**
     * A booking operator may deliver a parcel from the app (owner, 2026-12-22: "all branch staff"). One made on the
     * Users screen holds BOOKING_OPERATOR only, never the older OPERATOR role the delivery checks name. Appended to
     * the delivery calls alone: it opens no other movement step (in-scan, DRS, status override, undo).
     */
    public static final String OR_BOOKING_STAFF = " or hasRole('BOOKING_OPERATOR')";

    private DeliveryAccess() {
    }
}
