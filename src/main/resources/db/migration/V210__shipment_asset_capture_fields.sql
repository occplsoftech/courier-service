-- =============================================================================
-- V210 — Capture fields on shipment assets (delivery proof photos)
--
-- A proof photo (asset_type POD, kind PROOF) is stamped by the delivery app with the time and place it
-- was taken. The table is shipment_assets (V33). All columns are nullable, so every existing row
-- (booking photo, POD photo/signature, In Scan photo) is unaffected: captured_at NULL means "not
-- stamped".
--
-- latitude/longitude/accuracy_m are only populated when location_available is TRUE.
-- =============================================================================

ALTER TABLE shipment_assets
    ADD COLUMN captured_at        DATETIME(6)   NULL,
    ADD COLUMN latitude           DECIMAL(9,6)  NULL,
    ADD COLUMN longitude          DECIMAL(9,6)  NULL,
    ADD COLUMN accuracy_m         INT           NULL,
    ADD COLUMN location_available BOOLEAN       NULL;
