-- =============================================================================
-- V204 — Business customers with no contact number get the placeholder 9999999999 (owner, 2026-12-01).
--
-- Many old customers were imported without a phone. The placeholder is shared by all of them: the
-- per-company mobile uniqueness check skips it (Customer.PLACEHOLDER_MOBILE), and a new business customer
-- saved without a number gets it too. Individuals are untouched (they must give their own). Idempotent.
-- =============================================================================

UPDATE customers
SET mobile = '9999999999', updated_at = UTC_TIMESTAMP(6), version = version + 1
WHERE customer_type = 'BUSINESS'
  AND deleted = FALSE
  AND (mobile IS NULL OR TRIM(mobile) = '');
