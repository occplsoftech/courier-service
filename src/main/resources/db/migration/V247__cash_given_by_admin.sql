-- =============================================================================
-- V247 — Cash given by an admin (owner, 2026-12-09): a company admin sends money to a user by Google Pay / PhonePe /
-- UPI and records it under Cash Handover. The amount is added to that user's outstanding cash.
--
-- cash_handovers.kind = 'CASH_GIVEN': user_id = the admin who sent it, to_user_id = the user who got it, mode = UPI,
-- status APPROVED from the start (the admin is the one recording it). Voiding it takes the amount off again.
-- =============================================================================

ALTER TABLE cash_handovers
    DROP CHECK ck_cash_handover_kind,
    DROP CHECK ck_cash_handover_expense;

ALTER TABLE cash_handovers
    ADD CONSTRAINT ck_cash_handover_kind CHECK (kind IN ('HANDOVER', 'EXPENSE', 'UPI_BOOKING', 'CASH_GIVEN')),
    ADD CONSTRAINT ck_cash_handover_expense CHECK (
        (kind = 'HANDOVER' AND expense_category IS NULL AND (proof_image_url IS NOT NULL OR to_user_id IS NOT NULL))
        OR (kind IN ('UPI_BOOKING', 'CASH_GIVEN') AND expense_category IS NULL AND to_user_id IS NOT NULL)
        OR (kind = 'EXPENSE' AND expense_category IN
            ('PETROL', 'REFRESHMENTS', 'STATIONERY', 'LOCAL_CONVEYANCE', 'REPAIRS', 'UTILITIES', 'OTHER'))
    );
