-- =============================================================================
-- V270 — Charge recalculation register (Business Customer → Recalculate charges)
--
-- Credit bookings made before a customer's rate card / Charges Master was set up are priced
-- again from what is on file now. Each run is kept here: which customer and booking period,
-- why (the reason is required), who ran it and when (created_by / created_at), the totals,
-- and one line per shipment with its amount before and after. A shipment on a
-- pending-approval invoice moves to a new invoice (the old one is cancelled, never reused);
-- one on an approved invoice is not touched and is listed as skipped.
-- =============================================================================

CREATE TABLE charge_recalculation_runs (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NOT NULL,

    customer_id  BINARY(16)   NOT NULL,
    period_from  DATE         NOT NULL,
    period_to    DATE         NOT NULL,
    reason       VARCHAR(500) NOT NULL,

    shipments_changed INT            NOT NULL,
    shipments_skipped INT            NOT NULL,
    previous_total    DECIMAL(19, 2) NOT NULL,
    new_total         DECIMAL(19, 2) NOT NULL,
    -- Invoice numbers, comma separated: the pending invoices cancelled, and the ones raised in their place.
    cancelled_invoices VARCHAR(1000) NULL,
    new_invoices       VARCHAR(1000) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_charge_recalc_runs_customer (company_id, customer_id, created_at)
);

CREATE TABLE charge_recalculation_run_lines (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NOT NULL,

    run_id          BINARY(16)     NOT NULL,
    shipment_id     BINARY(16)     NOT NULL,
    shipment_number VARCHAR(50)    NOT NULL,
    booking_date    DATE           NULL,
    previous_amount DECIMAL(19, 2) NULL,
    new_amount      DECIMAL(19, 2) NULL,
    -- CHANGED | UNCHANGED | SKIPPED
    outcome         VARCHAR(20)    NOT NULL,
    message         VARCHAR(500)   NULL,
    invoice_number     VARCHAR(40) NULL,
    new_invoice_number VARCHAR(40) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_charge_recalc_lines_run (company_id, run_id),
    CONSTRAINT fk_charge_recalc_lines_run FOREIGN KEY (run_id)
        REFERENCES charge_recalculation_runs (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT ck_charge_recalc_lines_outcome CHECK (outcome IN ('CHANGED', 'UNCHANGED', 'SKIPPED'))
);

-- The screen, under Business Customer (company admin only on the server).
SET @now = UTC_TIMESTAMP(6);
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'recalculate-charges', 'Recalculate Charges', 'price_change', '/business-customer/recalculate-charges', 'CUSTOMER_BILLING', 9, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'business-customer' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'recalculate-charges' OR (x.deleted = FALSE AND x.route = '/business-customer/recalculate-charges'));
