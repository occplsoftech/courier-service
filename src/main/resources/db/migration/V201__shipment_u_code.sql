-- =============================================================================
-- V201 — U Code: an optional code typed at booking (OCCPL Operation booking screens) and printed on the
-- Delivery Challan DLC 2. Free text, up to 50 characters.
-- =============================================================================

ALTER TABLE shipments
    ADD COLUMN u_code VARCHAR(50) NULL AFTER remarks;
