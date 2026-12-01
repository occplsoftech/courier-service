-- =============================================================================
-- V206 — Expenses paid from cash in hand (User Performance Report)
--
-- A branch user who holds collected cash may spend some of it for the branch (petrol, tea,
-- stationery ...). They record it as an EXPENSE, with a category and an optional bill photo,
-- in the same table and the same approval flow as cash handovers (V191): a company admin or the
-- accounts desk approves or rejects it. Like an approved handover, an approved expense reduces
-- the user's outstanding cash. The branch wallet is untouched (it was debited at booking).
--
--   kind             HANDOVER (V191, unchanged) | EXPENSE
--   expense_category PETROL | REFRESHMENTS | STATIONERY | LOCAL_CONVEYANCE | REPAIRS | UTILITIES | OTHER
--                    (EXPENSE only)
--   proof_image_url  required for a handover, optional for an expense (tea often has no bill)
--
-- Existing rows become HANDOVER; nothing else changes for them.
-- =============================================================================

ALTER TABLE cash_handovers
    ADD COLUMN kind VARCHAR(20) NOT NULL DEFAULT 'HANDOVER' AFTER user_id,
    ADD COLUMN expense_category VARCHAR(30) NULL AFTER kind,
    MODIFY COLUMN proof_image_url VARCHAR(500) NULL;

ALTER TABLE cash_handovers
    ADD CONSTRAINT ck_cash_handover_kind CHECK (kind IN ('HANDOVER', 'EXPENSE')),
    ADD CONSTRAINT ck_cash_handover_expense CHECK (
        (kind = 'HANDOVER' AND expense_category IS NULL AND proof_image_url IS NOT NULL)
        OR (kind = 'EXPENSE' AND expense_category IN
            ('PETROL', 'REFRESHMENTS', 'STATIONERY', 'LOCAL_CONVEYANCE', 'REPAIRS', 'UTILITIES', 'OTHER'))
    );
