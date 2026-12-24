package com.courier.modules.partnerapplication.domain;

/**
 * The franchise model chosen on the form. Staff now settle on SUPER, BOOKING or DELIVERY ({@link #isOffered}); the
 * other two stay for the website form and older applications. On approval each becomes a branch type: SUPER a hub over a
 * territory, BOOKING a channel partner (CP), DELIVERY a pickup-delivery partner (PDP).
 */
public enum FranchiseType {
    SUPER,
    /** All permitted operations, under a Super Franchise that OCCPL assigns. */
    FRANCHISE,
    BOOKING,
    DELIVERY,
    /** Books parcels at its office counter only: no pickup or delivery. */
    BOOKING_COUNTER;

    /** One of the three types a franchise branch can be created as. */
    public boolean isOffered() {
        return this == SUPER || this == BOOKING || this == DELIVERY;
    }
}
