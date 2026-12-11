package com.courier.modules.vendorbilling.domain;

/** An inactive partner can't be picked for new work; its open lines still go into statements. */
public enum BillingPartnerStatus { ACTIVE, INACTIVE }
