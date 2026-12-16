-- =============================================================================
-- V272 — Business customer billing: proforma invoices, the final invoice series, GST split
--
-- Generate now raises a PROFORMA invoice (approval_status PENDING_APPROVAL, number PF/<FY>/<nnnn>). Its
-- series, date, PO details and credit period can be edited and its lines follow later booking edits. "Create
-- invoice" (approve) turns it into the FINAL tax invoice: invoice_number becomes <FY>/<MON>/<n> (e.g.
-- 2026-27/DEC/105), one running number per financial year (April–March), starting from the number set in
-- the invoice settings. proforma_number keeps the proforma's own number.
--
-- GST is worked out on the invoice: taxable_amount × gst_percent, as CGST + SGST (half each) when the
-- customer is in the company's state, IGST otherwise. Additional charges (expenses) stay without GST.
-- Grand total is rounded to the rupee (round_off). Invoices raised before this keep NULL in the new amount
-- columns (their totals are unchanged).
-- =============================================================================

ALTER TABLE customer_invoices
    ADD COLUMN proforma_number   VARCHAR(40)    NULL AFTER invoice_number,
    ADD COLUMN series_fy         VARCHAR(7)     NULL AFTER proforma_number,
    ADD COLUMN series_no         INT            NULL AFTER series_fy,
    ADD COLUMN finalized_at      TIMESTAMP(6)   NULL,
    ADD COLUMN taxable_amount    DECIMAL(14, 2) NULL,
    ADD COLUMN expense_amount    DECIMAL(14, 2) NULL,
    ADD COLUMN gst_percent       DECIMAL(5, 2)  NULL,
    ADD COLUMN cgst_amount       DECIMAL(14, 2) NULL,
    ADD COLUMN sgst_amount       DECIMAL(14, 2) NULL,
    ADD COLUMN igst_amount       DECIMAL(14, 2) NULL,
    ADD COLUMN round_off         DECIMAL(14, 2) NULL,
    ADD COLUMN supply_state      VARCHAR(60)    NULL,
    ADD COLUMN supply_state_code VARCHAR(2)     NULL,
    ADD COLUMN po_number         VARCHAR(50)    NULL,
    ADD COLUMN po_date           DATE           NULL,
    ADD COLUMN vendor_code       VARCHAR(50)    NULL,
    ADD COLUMN credit_days       INT            NOT NULL DEFAULT 0,
    -- The final number chosen on the proforma (Edit); taken, if still free, when the final invoice is created.
    ADD COLUMN planned_invoice_number VARCHAR(40) NULL,
    ADD UNIQUE KEY uk_cinv_company_series (company_id, series_fy, series_no),
    ADD KEY idx_cinv_company_proforma (company_id, proforma_number);

ALTER TABLE customer_invoice_lines
    ADD COLUMN destination_city VARCHAR(100)   NULL AFTER destination_pincode,
    ADD COLUMN mode             VARCHAR(60)    NULL AFTER destination_city,
    ADD COLUMN taxable_amount   DECIMAL(14, 2) NULL AFTER expense_note;

-- One row per company: where the final invoice series continues from, and what the tax invoice prints.
CREATE TABLE customer_invoice_settings (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NOT NULL,

    -- The next final invoice's running number in next_invoice_fy (e.g. 105 in 2026-27). A later FY starts at 1.
    next_invoice_no     INT          NOT NULL DEFAULT 1,
    next_invoice_fy     VARCHAR(7)   NULL,
    default_credit_days INT          NOT NULL DEFAULT 0,
    msme_reg_no         VARCHAR(50)  NULL,
    bank_account_no     VARCHAR(40)  NULL,
    bank_ifsc           VARCHAR(20)  NULL,
    bank_name           VARCHAR(100) NULL,
    bank_branch         VARCHAR(150) NULL,
    sac_code            VARCHAR(10)  NOT NULL DEFAULT '996812',
    service_description VARCHAR(100) NOT NULL DEFAULT 'Courier and Logistics',
    -- One term per line; NULL prints the standard five.
    terms               TEXT         NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_cinv_settings_company (company_id)
);

-- Invoices already approved are final under their old numbers (BIyymm-nnnn); pending ones become proformas
-- and get the PF number when they are next generated/edited (their invoice_number stays until "Create invoice").
UPDATE customer_invoices SET finalized_at = approved_at WHERE approval_status = 'APPROVED' AND finalized_at IS NULL;
UPDATE customer_invoices SET proforma_number = invoice_number WHERE approval_status <> 'APPROVED' AND proforma_number IS NULL;
