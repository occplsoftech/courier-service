-- =============================================================================
-- V258 — Vendor billing phase 6: monthly fixed charges (docs/superpowers/specs/2026-12-11-vendor-billing-design.md,
-- "Phase 6"). A MONTHLY_FIXED rate line covers the ticked business customers' traffic on its leg for a fixed amount a
-- month: per customer (each its own amount) or one amount for the group. Covered shipments get a cost line of 0 so
-- their volume is counted; on the 1st one fixed line per customer (or per group) is written for the month before.
-- =============================================================================

ALTER TABLE rate_lines
    ADD COLUMN fixed_mode          VARCHAR(15)   NULL COMMENT 'MONTHLY_FIXED only: PER_CUSTOMER or GROUP' AFTER fallback_rate,
    ADD COLUMN group_amount        DECIMAL(12,2) NULL COMMENT 'GROUP: the monthly amount for all ticked customers' AFTER fixed_mode,
    ADD COLUMN group_prorate       BOOLEAN       NULL COMMENT 'GROUP: pro-rata for the days at least one customer was covered' AFTER group_amount,
    ADD COLUMN group_lr_cap        INT           NULL COMMENT 'GROUP: LRs a month covered by the amount' AFTER group_prorate,
    ADD COLUMN group_over_cap_rate DECIMAL(12,2) NULL COMMENT 'GROUP: per LR above the cap' AFTER group_lr_cap,
    ADD CONSTRAINT ck_rate_line_fixed_mode CHECK (fixed_mode IS NULL OR fixed_mode IN ('PER_CUSTOMER', 'GROUP')),
    ADD CONSTRAINT ck_rate_line_group CHECK ((group_amount IS NULL OR group_amount >= 0) AND (group_lr_cap IS NULL OR group_lr_cap >= 0)
        AND (group_over_cap_rate IS NULL OR group_over_cap_rate >= 0));

CREATE TABLE rate_fixed_customers (
    id              BINARY(16)    NOT NULL,
    company_id      BINARY(16)    NOT NULL,
    card_id         BINARY(16)    NOT NULL,
    line_id         BINARY(16)    NOT NULL,
    customer_id     BINARY(16)    NOT NULL COMMENT 'A business customer (customers.id)',
    monthly_amount  DECIMAL(12,2) NULL COMMENT 'PER_CUSTOMER only, before GST',
    covered_from    DATE          NOT NULL,
    covered_to      DATE          NULL COMMENT 'Null = open',
    prorate         BOOLEAN       NOT NULL DEFAULT TRUE COMMENT 'PER_CUSTOMER: part month by days, else the full month',
    lr_cap          INT           NULL,
    over_cap_rate   DECIMAL(12,2) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_fixed_customer (line_id, customer_id),
    KEY idx_fixed_customer_card (company_id, card_id),
    CONSTRAINT fk_fixed_customer_card FOREIGN KEY (card_id) REFERENCES rate_cards (id) ON DELETE RESTRICT,
    CONSTRAINT fk_fixed_customer_line FOREIGN KEY (line_id) REFERENCES rate_lines (id) ON DELETE RESTRICT,
    CONSTRAINT fk_fixed_customer_customer FOREIGN KEY (customer_id) REFERENCES customers (id) ON DELETE RESTRICT,
    CONSTRAINT ck_fixed_customer_dates CHECK (covered_to IS NULL OR covered_to >= covered_from),
    CONSTRAINT ck_fixed_customer_amounts CHECK ((monthly_amount IS NULL OR monthly_amount >= 0) AND (lr_cap IS NULL OR lr_cap >= 0)
        AND (over_cap_rate IS NULL OR over_cap_rate >= 0))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Business customers a MONTHLY_FIXED rate line covers';

-- The monthly fixed line: unit CUSTOMER (one customer) or GROUP (the rate line's group), dated the month's last day.
ALTER TABLE cost_lines
    DROP CHECK ck_cost_line_source,
    DROP CHECK ck_cost_line_unit;
ALTER TABLE cost_lines
    ADD COLUMN fixed_lrs  INT NULL COMMENT 'Monthly fixed line: LRs of the covered customer(s) in the month' AFTER boxes,
    ADD COLUMN fixed_days INT NULL COMMENT 'Monthly fixed line: days covered in the month' AFTER fixed_lrs,
    ADD CONSTRAINT ck_cost_line_source CHECK (source_type IN ('MANIFEST_DISPATCH', 'DELIVERY', 'PICKUP', 'RTO', 'MONTHLY_FIXED')),
    ADD CONSTRAINT ck_cost_line_unit CHECK (unit_type IN ('MANIFEST', 'SHIPMENT', 'CUSTOMER', 'GROUP'));
