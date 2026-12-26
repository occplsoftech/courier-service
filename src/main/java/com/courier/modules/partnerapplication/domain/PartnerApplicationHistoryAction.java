package com.courier.modules.partnerapplication.domain;

public enum PartnerApplicationHistoryAction {
    SUBMITTED,
    STATUS_CHANGED,
    NOTE,
    APPROVAL,
    /** Ownership, location tier or franchise type changed by staff. */
    DETAILS_CHANGED,
    /** The branch and its login were created from the approved application. */
    BRANCH_CREATED,
    /** An onboarding step was finished or reopened. */
    ONBOARDING,
    /** The franchise or the office changed its PIN codes, services or cut-off times. */
    AREAS_CHANGED
}
