-- =============================================================================
-- V274 — Credit customer GST %
--
-- The GST rate applied on customer (credit) invoices, configured per company in the
-- Finance section next to gst_percentage. Booking prices are unchanged: shipments are
-- still priced at gst_percentage. Default 18.00.
-- =============================================================================

ALTER TABLE company_settings_config
    ADD COLUMN customer_gst_percentage DECIMAL(5,2) NOT NULL DEFAULT 18.00
        AFTER gst_percentage;
