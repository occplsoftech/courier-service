-- =============================================================================
-- V298 — The courier's journey on the website's tracking page.
--
-- shipway_tracking: where the courier last scanned the parcel, its scans (JSON list, newest first), the delivery date it
--   expects and its own tracking link, as Shipway last sent them.
-- =============================================================================

ALTER TABLE shipway_tracking
    ADD COLUMN location     VARCHAR(160) NULL AFTER status_at,
    ADD COLUMN expected_on  VARCHAR(40)  NULL AFTER location,
    ADD COLUMN tracking_url VARCHAR(500) NULL AFTER expected_on,
    ADD COLUMN scans        MEDIUMTEXT   NULL AFTER tracking_url;
