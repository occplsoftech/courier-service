-- =============================================================================
-- V244 — cash_handovers checks caught up with V234 and V235 (fix: "unexpected error" on handing cash to a colleague).
--
-- V206's checks allowed only kinds HANDOVER / EXPENSE and required a proof image on every HANDOVER. Since V234 a
-- handover to a colleague (to_user_id set) needs no image — the colleague confirms it — and since V235 a QR/UPI cash
-- booking into an admin's account raises kind UPI_BOOKING (no image, to_user_id = the admin). Both inserts were refused
-- by the database. Now: HANDOVER needs a proof image unless it is handed to a user; UPI_BOOKING always names its admin.
-- =============================================================================

ALTER TABLE cash_handovers
    DROP CHECK ck_cash_handover_kind,
    DROP CHECK ck_cash_handover_expense;

ALTER TABLE cash_handovers
    ADD CONSTRAINT ck_cash_handover_kind CHECK (kind IN ('HANDOVER', 'EXPENSE', 'UPI_BOOKING')),
    ADD CONSTRAINT ck_cash_handover_expense CHECK (
        (kind = 'HANDOVER' AND expense_category IS NULL AND (proof_image_url IS NOT NULL OR to_user_id IS NOT NULL))
        OR (kind = 'UPI_BOOKING' AND expense_category IS NULL AND to_user_id IS NOT NULL)
        OR (kind = 'EXPENSE' AND expense_category IN
            ('PETROL', 'REFRESHMENTS', 'STATIONERY', 'LOCAL_CONVEYANCE', 'REPAIRS', 'UTILITIES', 'OTHER'))
    );
