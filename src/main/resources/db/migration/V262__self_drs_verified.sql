-- =============================================================================
-- V262 — Self DRS "Verify & Print": who at the branch checked a DRS the delivery boy made himself in the app
-- (Make my DRS) and printed it, and when. Kept on every row of the run, like drs_number and vehicle_id.
-- The first verification stays; reprints do not move it.
-- =============================================================================
ALTER TABLE delivery_assignment
    ADD COLUMN verified_by BINARY(16) NULL,
    ADD COLUMN verified_at DATETIME(6) NULL;
