package com.courier.modules.vendorbilling.domain;

/** A stretch of a parcel's journey a partner is paid for. Each rate line prices one leg. */
public enum Leg {
    /** Picking a parcel up from the customer. */
    FIRST_MILE,
    /** Carrying a manifest from our branch or hub to the partner. */
    LINEHAUL,
    /** Delivering to the consignee. */
    LAST_MILE,
    /** Bringing an undelivered parcel back. */
    RTO,
    /** Collecting a return from the consignee. */
    REVERSE_PICKUP
}
