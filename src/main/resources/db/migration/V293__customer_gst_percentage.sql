-- =============================================================================
-- V293 — GST % per customer
--
-- The GST rate on this customer's invoices. NULL = the company's Credit customer
-- GST % (company_settings_config.customer_gst_percentage). Booking prices are unchanged.
-- =============================================================================

ALTER TABLE customers
    ADD COLUMN gst_percentage DECIMAL(5,2) NULL
        AFTER gst_number;
