-- =============================================================================
-- V222 — Self drop: the customer brings the parcel to the branch
--
-- The branch marks the pickup request "self drop": it is collected at the counter, so
-- no Pickup-Delivery Partner (delivery boy) is assigned and no pickup earning is due.
-- self_drop TRUE means the parcel was received at the branch, not collected outside.
-- =============================================================================

ALTER TABLE pickup_requests
    ADD COLUMN self_drop BOOLEAN NOT NULL DEFAULT FALSE;
