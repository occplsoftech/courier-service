-- =============================================================================
-- V234 — Hand over cash to another user of the branch (owner, 2026-12-08)
--
-- cash_handovers.to_user_id: the user the cash is handed to (a user of the same branch). They approve or reject it; on
-- approval the amount leaves the giver's outstanding cash and joins the receiver's (User Performance). Null: a handover
-- to the branch desk, approved by a branch manager, the accounts desk or a company admin, as before. No wallet effect.
-- =============================================================================

ALTER TABLE cash_handovers
    ADD COLUMN to_user_id BINARY(16) NULL AFTER user_id,
    ADD INDEX idx_cash_handover_to_user (company_id, to_user_id, status);
