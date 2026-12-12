package com.courier.modules.vendorbilling.domain;

/**
 * Priced (frozen and billable), provisional (priced, but waiting for the parcel to come back to us: an RTO not yet
 * scanned in at the booking branch), waiting to be priced, or reversed (no longer owed).
 */
public enum CostLineStatus { PRICED, PROVISIONAL, UNPRICED, REVERSED }
