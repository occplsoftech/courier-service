package com.courier.modules.partnerapplication.domain;

/**
 * Where an application is in review. NEW on submission; the team moves it on from the admin app. APPROVED is final;
 * a REJECTED or ON_HOLD application can be reopened (moved back to CONTACTED or later).
 */
public enum PartnerApplicationStatus {
    NEW,
    CONTACTED,
    SHORTLISTED,
    KYC_SUBMITTED,
    APPROVED,
    ON_HOLD,
    REJECTED;

    /** Whether the team may move an application from this status to {@code next}. Nothing goes back to NEW. */
    public boolean canMoveTo(PartnerApplicationStatus next) {
        return next != null && next != this && next != NEW && this != APPROVED;
    }

    /** Still being worked: a second application from the same mobile is pointed back at this one. */
    public boolean isOpen() {
        return this != APPROVED && this != REJECTED;
    }
}
