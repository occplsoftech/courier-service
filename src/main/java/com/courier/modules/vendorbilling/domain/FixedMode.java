package com.courier.modules.vendorbilling.domain;

/** How a MONTHLY_FIXED rate line charges its ticked customers: each its own amount, or one amount for them all. */
public enum FixedMode { PER_CUSTOMER, GROUP }
