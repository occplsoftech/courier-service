package com.courier.modules.partnerapplication.domain;

/**
 * The franchise model chosen on the form. On approval (phase 3) each becomes a branch type: SUPER a hub over a
 * territory, BOOKING a channel partner (CP), DELIVERY a pickup-delivery partner (PDP).
 */
public enum FranchiseType {
    SUPER,
    BOOKING,
    DELIVERY
}
