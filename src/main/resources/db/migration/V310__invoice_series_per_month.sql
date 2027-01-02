-- =============================================================================
-- V310 — Final invoice numbers start again every month (owner, 2027-01-02)
--
-- 2026-27/DEC/158 is December's last invoice; January starts at 2026-27/JAN/001 (V272 ran one number on through the
-- financial year). The series is now the financial year AND the month: series_month holds the month (JAN), read from
-- the numbers already issued. The settings' next number applies to one month (next_invoice_month), so setting 2 in
-- January gives 2026-27/JAN/002 while December's 158 stays as it is.
-- =============================================================================

ALTER TABLE customer_invoices
    ADD COLUMN series_month VARCHAR(3) NULL AFTER series_fy;

UPDATE customer_invoices
SET series_month = UPPER(SUBSTRING_INDEX(SUBSTRING_INDEX(invoice_number, '/', 2), '/', -1))
WHERE series_fy IS NOT NULL AND invoice_number REGEXP '^[0-9]{4}-[0-9]{2}/[A-Za-z]{3}/[0-9]+$';

ALTER TABLE customer_invoices
    DROP INDEX uk_cinv_company_series,
    ADD UNIQUE KEY uk_cinv_company_series (company_id, series_fy, series_month, series_no);

-- The month the next number is for; NULL (set before V310) = not set, the month's series simply runs on.
ALTER TABLE customer_invoice_settings
    ADD COLUMN next_invoice_month VARCHAR(3) NULL AFTER next_invoice_fy;
