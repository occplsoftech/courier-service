package com.courier.modules.vendorbilling.domain;

/** A partner statement's stage (V256). SETTLED: a receivable received, or nothing to pay; CARRIED: a receivable taken into a later statement. */
public enum StatementStatus { DRAFT, SENT, ACCEPTED, INVOICE_RECEIVED, MATCHED, PENDING_APPROVAL, APPROVED, PAID, SETTLED, CARRIED }
