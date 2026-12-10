-- =============================================================================
-- V248 — Self DRS: a delivery assignment the delivery boy put on his own DRS from the app (Make my DRS),
-- not one the office made. Staff see "Self DRS" on the DRS report and DRS detail.
-- =============================================================================
ALTER TABLE delivery_assignment
    ADD COLUMN self_made TINYINT(1) NOT NULL DEFAULT 0;
