package com.courier.modules.vendorbilling.domain;

/** Draft (editable), waiting for approval, approved (read-only, prices parcels), or retired (replaced, kept for history). */
public enum RateCardStatus { DRAFT, PENDING_APPROVAL, APPROVED, RETIRED }
