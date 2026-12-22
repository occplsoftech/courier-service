-- =============================================================================
-- V288 — GST bill for a cash (Paid) booking without a business customer
--
-- One live bill per shipment, numbered CB/<FY>/<nnnn> in its own series per company and financial year (April–March),
-- apart from the business customer invoices' series. The bill keeps the figures it was issued with: a later edit of the
-- booking does not change it (cancel it and issue a new one). A cancelled bill keeps its number.
-- =============================================================================

CREATE TABLE cash_bills (
    id                 BINARY(16)     NOT NULL,
    company_id         BINARY(16)     NOT NULL,
    shipment_id        BINARY(16)     NOT NULL,
    shipment_number    VARCHAR(50)    NOT NULL,

    bill_number        VARCHAR(20)    NOT NULL,
    series_fy          VARCHAR(7)     NOT NULL,
    series_no          INT            NOT NULL,
    bill_date          DATE           NOT NULL,
    status             VARCHAR(20)    NOT NULL,
    cancel_reason      VARCHAR(255)   NULL,

    customer_name      VARCHAR(150)   NOT NULL,
    customer_address   VARCHAR(500)   NULL,
    customer_mobile    VARCHAR(20)    NULL,
    customer_gstin     VARCHAR(15)    NULL,
    supply_state_code  VARCHAR(2)     NULL,
    supply_state       VARCHAR(60)    NULL,

    -- [{"label": "Freight", "amount": 100.00}, …]: adds up to taxable_amount
    charge_lines       TEXT           NOT NULL,
    taxable_amount     DECIMAL(14, 2) NOT NULL,
    non_taxable_amount DECIMAL(14, 2) NOT NULL DEFAULT 0,
    gst_percent        DECIMAL(5, 2)  NOT NULL,
    cgst_amount        DECIMAL(14, 2) NOT NULL,
    sgst_amount        DECIMAL(14, 2) NOT NULL,
    igst_amount        DECIMAL(14, 2) NOT NULL,
    round_off          DECIMAL(14, 2) NOT NULL,
    total_amount       DECIMAL(14, 2) NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    -- Set only while the bill is live, so a shipment can have one live bill and any number of cancelled ones.
    live_shipment_id BINARY(16) GENERATED ALWAYS AS (CASE WHEN status = 'ISSUED' AND deleted = 0 THEN shipment_id END) STORED,

    PRIMARY KEY (id),
    UNIQUE KEY uk_cash_bills_number (company_id, bill_number),
    UNIQUE KEY uk_cash_bills_series (company_id, series_fy, series_no),
    UNIQUE KEY uk_cash_bills_live (company_id, live_shipment_id),
    KEY idx_cash_bills_shipment (company_id, shipment_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'GST bills of cash (Paid) bookings without a business customer';

-- The last number used; its row is locked while a bill is being issued, so numbers have no gaps and no duplicates.
CREATE TABLE cash_bill_series (
    company_id BINARY(16) NOT NULL,
    series_fy  VARCHAR(7) NOT NULL,
    last_no    INT        NOT NULL,
    PRIMARY KEY (company_id, series_fy)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Running number of cash bills per company and financial year';
