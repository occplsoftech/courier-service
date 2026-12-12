package com.courier.modules.approval.domain;

/** What an approval request is about. Each type has one {@code ApprovalHandler} that acts on the outcome. */
public enum ApprovalSubjectType {
    /** A billing partner's new bank account: used for payouts only once approved. */
    PARTNER_BANK
}
