package com.courier.modules.finance.domain;

/** What a cash-in-hand entry is (V206). Both settle the user's outstanding cash once approved. */
public enum CashHandoverKind {
    /** Cash given to the branch / company (V191). */
    HANDOVER,
    /** Cash spent for the branch: petrol, tea, stationery ... (V206). */
    EXPENSE,
    /** Raised by a cash booking paid by QR/UPI into a company admin's account (V235): the booking user owes it until
     *  that admin approves. */
    UPI_BOOKING
}
