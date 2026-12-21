package com.courier.modules.finance.domain;

/** What a cash-in-hand entry is (V206). Both settle the user's outstanding cash once approved. */
public enum CashHandoverKind {
    /** Cash given to the branch / company (V191). */
    HANDOVER,
    /** Cash spent for the branch: petrol, tea, stationery ... (V206). */
    EXPENSE,
    /** Raised by a cash booking paid by QR/UPI into a company admin's account (V235): the booking user owes it until
     *  that admin approves. */
    UPI_BOOKING,
    /** Money a company admin sent to a user by Google Pay / PhonePe / UPI (V247): recorded by the admin (user_id) for
     *  the user who got it (to_user_id), approved on the spot, and added to that user's outstanding cash. */
    CASH_GIVEN,
    /** Debit from a user's petty cash (V279): a company admin takes an amount off what the user (to_user_id) holds, e.g.
     *  cash handed to the wrong user by mistake. Recorded by the admin (user_id), approved on the spot, a reason
     *  required. Voiding it puts the amount back. */
    CASH_TAKEN
}
