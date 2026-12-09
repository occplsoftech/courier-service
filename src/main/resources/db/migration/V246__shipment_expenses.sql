-- =============================================================================
-- V246 — Additional charges / expenses added to a shipment after booking, each with a reason.
--
-- Billed on the customer's invoice with the shipment (owner, 2026-12-09: as entered, no GST added). They can be
-- added or removed until the shipment is on a live invoice. Branch staff and company admins add them.
-- customer_invoice_lines keep what was billed: the expenses' total and their reasons.
-- =============================================================================

CREATE TABLE shipment_expenses (
    id          BINARY(16)    NOT NULL,
    company_id  BINARY(16)    NOT NULL,
    shipment_id BINARY(16)    NOT NULL,
    amount      DECIMAL(12,2) NOT NULL,
    reason      VARCHAR(255)  NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_shipment_expenses_shipment (company_id, shipment_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Additional charges / expenses on a shipment, billed with it (no GST)';

ALTER TABLE customer_invoice_lines
    ADD COLUMN expense_amount DECIMAL(14,2) NOT NULL DEFAULT 0 AFTER gst_amount,
    ADD COLUMN expense_note   VARCHAR(500)  NULL AFTER expense_amount;
