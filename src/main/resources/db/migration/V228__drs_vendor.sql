-- =============================================================================
-- V228: a DRS may be taken out by a vendor
--
-- delivery_assignment.vendor_branch_id: the vendor (a Pickup-Delivery Partner branch) named on the DRS,
-- instead of a staff delivery boy (delivery_user_id) or a co-loader (co_loader_id). Recorded for the DRS
-- and its print only: delivery_branch_id, commission and partner earnings do not change.
-- =============================================================================

ALTER TABLE delivery_assignment
    ADD COLUMN vendor_branch_id BINARY(16) NULL AFTER co_loader_id;
