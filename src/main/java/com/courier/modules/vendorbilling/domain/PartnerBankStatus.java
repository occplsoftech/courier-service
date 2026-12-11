package com.courier.modules.vendorbilling.domain;

/** {@code PENDING} until its approval request is approved; one {@code ACTIVE} account per partner. */
public enum PartnerBankStatus { PENDING, ACTIVE, REJECTED, REPLACED }
