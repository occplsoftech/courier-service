package com.courier.modules.approval.domain;

/** What an approval request is about. Each type has one {@code ApprovalHandler} that acts on the outcome. */
public enum ApprovalSubjectType {
    /** A billing partner's new bank account: used for payouts only once approved. */
    PARTNER_BANK,
    /** A partner's rate card (a new card or a new version): prices parcels only once approved. */
    RATE_CARD,
    /** A partner's monthly statement: paid only once approved. */
    STATEMENT,
    /** A credit or debit note to a partner: billed only once approved. */
    ADJUSTMENT_NOTE
}
