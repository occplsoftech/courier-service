-- =============================================================================
-- V248 — A manifest may name a vendor (a Pickup-Delivery Partner branch), as a DRS can (V228).
--
-- manifests.vendor_branch_id: the vendor the parcels go out with, separate from the co-loader (co_loader_id). Recorded
-- for the manifest, its card and its print; the destination branch, commission and partner earnings do not change.
-- =============================================================================

ALTER TABLE manifests
    ADD COLUMN vendor_branch_id BINARY(16) NULL AFTER co_loader_id;
