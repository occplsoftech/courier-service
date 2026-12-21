-- =============================================================================
-- V280 — Customer tax invoice: per-shipment charge breakup, company stamp, invoice contact
--
-- IS011: the invoice lists each shipment's charges in separate columns (Freight, Docket, Mathadi, Packing,
-- Fuel Surcharge, FOV, ODA, Other). Docket, mathadi and packing were summed into handling_charge (portal
-- bookings) or other_charges (staff bookings); new bookings now also keep them apart. Older shipments keep
-- NULL here, and their invoice line shows that part under Other.
--
-- IS017 / IS018: the invoice settings take a company stamp image (printed above "Authorised Signature") and an
-- invoice-only phone, e-mail and website for the invoice footer (NULL = the company profile's).
-- =============================================================================

ALTER TABLE shipment_charges
    ADD COLUMN docket_charge  DECIMAL(19, 4) NULL,
    ADD COLUMN mathadi_charge DECIMAL(19, 4) NULL,
    ADD COLUMN packing_charge DECIMAL(19, 4) NULL;

-- The breakup as billed. NULL on lines raised before V280 (the sheet then prints the total only).
ALTER TABLE customer_invoice_lines
    ADD COLUMN freight_charge DECIMAL(14, 2) NULL,
    ADD COLUMN docket_charge  DECIMAL(14, 2) NULL,
    ADD COLUMN mathadi_charge DECIMAL(14, 2) NULL,
    ADD COLUMN packing_charge DECIMAL(14, 2) NULL,
    ADD COLUMN fuel_charge    DECIMAL(14, 2) NULL,
    ADD COLUMN fov_charge     DECIMAL(14, 2) NULL,
    ADD COLUMN oda_charge     DECIMAL(14, 2) NULL,
    ADD COLUMN other_charge   DECIMAL(14, 2) NULL;

ALTER TABLE customer_invoice_settings
    -- data:image/png|jpeg|webp;base64,… (at most 150 KB before encoding).
    ADD COLUMN stamp_data_url  MEDIUMTEXT   NULL,
    ADD COLUMN invoice_phone   VARCHAR(30)  NULL,
    ADD COLUMN invoice_email   VARCHAR(150) NULL,
    ADD COLUMN invoice_website VARCHAR(150) NULL;
