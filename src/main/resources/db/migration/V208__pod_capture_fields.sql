-- =============================================================================
-- V208 — POD capture fields and clock check
--
-- Date/time/GPS captured by the delivery app at the moment the POD photo is taken.
-- Table name is pod_verification (singular) per V48. All columns are nullable (or
-- defaulted) so existing rows and non-app uploads (company upload, bulk upload) are
-- unaffected: captured_at NULL means "not captured by the app".
--
-- latitude/longitude/accuracy_m are only populated when location_available is TRUE.
-- clock_mismatch is TRUE when |server time - captured_at| exceeds 5 minutes; it is
-- informational and never blocks an upload.
-- =============================================================================

ALTER TABLE pod_verification
    ADD COLUMN captured_at        DATETIME(6)   NULL,
    ADD COLUMN latitude           DECIMAL(9,6)  NULL,
    ADD COLUMN longitude          DECIMAL(9,6)  NULL,
    ADD COLUMN accuracy_m         INT           NULL,
    ADD COLUMN location_available BOOLEAN       NULL,
    ADD COLUMN clock_mismatch     BOOLEAN       NOT NULL DEFAULT FALSE;
