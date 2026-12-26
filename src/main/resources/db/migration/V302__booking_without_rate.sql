-- =============================================================================
-- V302 — Credit bookings without a rate ("Rate pending")
--
-- Owner request 2026-12-26: a credit booking must be possible although no rate is set up
-- for the customer, service and destination. Company Settings → Shipment now has "Allow
-- credit booking without a rate" (off by default). When it is on, such a booking is saved
-- with no freight and marked rate_pending = TRUE. It is left off customer invoices until
-- it is priced (Recalculate charges once the rate exists, or a Rate/KG typed by an admin).
-- =============================================================================

ALTER TABLE company_settings_config
    ADD COLUMN allow_booking_without_rate BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE shipments
    ADD COLUMN rate_pending BOOLEAN NOT NULL DEFAULT FALSE;
