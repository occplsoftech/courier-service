package com.courier.modules.forwarding.shipway.domain;

/** What the partner's status did to our shipment: nothing yet, delivered it, started its return, or flagged it for staff. */
public enum ShipwayOutcome {
    NONE,
    DELIVERED,
    RTO,
    FLAGGED
}
