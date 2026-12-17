-- =============================================================================
-- V276 — Shipments priced at the default rate
--
-- A Business Customer with no rate of their own for a service (no imported rate
-- structure, no zone rate) is still priced from the company zone tariff or District
-- Level Freight and may book. Such a shipment is now marked default_rate = TRUE.
-- Existing rows and every cash booking stay FALSE.
-- =============================================================================

ALTER TABLE shipments
    ADD COLUMN default_rate BOOLEAN NOT NULL DEFAULT FALSE;
