-- =============================================================================
-- V219 — Removing a POD photo or signature
--
-- The company admin can remove a shipment's POD photo and signature (a wrong or unreadable
-- one) and add a new one. The row is kept for the audit trail and only marked removed:
-- removed_at NULL = shown, as every existing row is.
-- =============================================================================

ALTER TABLE shipment_assets
    ADD COLUMN removed_at DATETIME(6) NULL,
    ADD COLUMN removed_by BINARY(16)  NULL;
