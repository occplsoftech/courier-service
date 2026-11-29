-- =============================================================================
-- V196 — A business customer's mobile is optional (old customer import, 2026-11-29)
--
-- The old software's business customers include many without a phone, with a placeholder (9999999999) or with the
-- same number as a sister unit. They are imported with no mobile (a shared number goes to the alternate mobile);
-- a mobile, when there is one, is still unique within the company (checked by the application, as before).
-- A business customer's GST number is optional too (application rule; the column was always nullable).
-- =============================================================================

ALTER TABLE customers
    MODIFY COLUMN mobile VARCHAR(20) NULL;
