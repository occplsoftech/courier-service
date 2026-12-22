-- =============================================================================
-- V286 — Company setting: POD photo required before a delivery person marks Delivered
--
-- QA IS005 (owner decision 2026-12-21): a delivery person must be able to mark a
-- shipment Delivered without uploading a POD photo. Company Settings → Shipment now
-- has "POD photo required"; when it is off (the default, for every company) the app
-- may deliver before a photo is uploaded. A photo that is uploaded is still checked
-- and linked as before, and a delivery with no POD still shows in POD Pending so
-- staff can chase it. When it is on, delivery needs the app POD photo, as before.
-- Pickup-Delivery Partner branches keep their own photo rule either way.
-- =============================================================================

ALTER TABLE company_settings_config
    ADD COLUMN pod_photo_required BOOLEAN NOT NULL DEFAULT FALSE;
