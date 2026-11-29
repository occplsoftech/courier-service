-- =============================================================================
-- V194 — Shipments imported from the old software (2026-11-29)
--
-- legacy_order_id: the old software's Order ID of a shipment brought in by the Import old shipments sheet
-- (NULL for shipments booked here). Re-uploading a sheet finds the shipment by it and moves its status on instead of
-- adding it twice. Imported shipments are never billed here: the customer invoice and the nightly booking summary
-- e-mail leave them out.
-- =============================================================================

ALTER TABLE shipments
    ADD COLUMN legacy_order_id VARCHAR(40) NULL,
    ADD UNIQUE KEY uk_shipments_company_legacy_order (company_id, legacy_order_id);
