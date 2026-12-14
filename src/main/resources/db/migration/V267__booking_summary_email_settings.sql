-- =============================================================================
-- V267 — Booking summary e-mail: per-company switch and Cc
--
-- Company Settings → Notification now turns the nightly 23:30 IST booking summary
-- e-mail to business customers on or off for the company, and lists the addresses
-- copied (Cc) on it. Until now both were server-wide (app.booking-summary-email.*),
-- so a Cc list reached every company on the server.
--
-- Existing companies keep what they had: the e-mail on, Cc to the three addresses
-- the owner set on 2026-12-14. New companies start on, with no Cc.
-- (company_settings_config is the structured CompanySettings row; company_settings is the
-- older key/value table and is not touched.)
-- =============================================================================

ALTER TABLE company_settings_config
    ADD COLUMN booking_summary_email_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN booking_summary_email_cc VARCHAR(500) NULL;

UPDATE company_settings_config
SET booking_summary_email_cc = 'admin@occpllogistics.com,info@occpllogistics.com,it.shubham.rk@gmail.com';
