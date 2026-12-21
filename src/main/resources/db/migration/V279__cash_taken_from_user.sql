-- =============================================================================
-- V279 — Debit from a user's petty cash (owner, 2026-12-21): cash is sometimes handed or sent to the wrong user. A
-- company admin can now take an amount off a user's cash in hand, with a reason.
--
-- cash_handovers.kind = 'CASH_TAKEN': user_id = the admin who recorded it, to_user_id = the user debited, mode = CASH,
-- status APPROVED from the start, remarks = the reason. Voiding it puts the amount back.
-- =============================================================================

ALTER TABLE cash_handovers
    DROP CHECK ck_cash_handover_kind,
    DROP CHECK ck_cash_handover_expense;

ALTER TABLE cash_handovers
    ADD CONSTRAINT ck_cash_handover_kind CHECK (kind IN ('HANDOVER', 'EXPENSE', 'UPI_BOOKING', 'CASH_GIVEN', 'CASH_TAKEN')),
    ADD CONSTRAINT ck_cash_handover_expense CHECK (
        (kind = 'HANDOVER' AND expense_category IS NULL AND (proof_image_url IS NOT NULL OR to_user_id IS NOT NULL))
        OR (kind IN ('UPI_BOOKING', 'CASH_GIVEN', 'CASH_TAKEN') AND expense_category IS NULL AND to_user_id IS NOT NULL)
        OR (kind = 'EXPENSE' AND expense_category IN
            ('PETROL', 'REFRESHMENTS', 'STATIONERY', 'LOCAL_CONVEYANCE', 'REPAIRS', 'UTILITIES', 'OTHER'))
    );
