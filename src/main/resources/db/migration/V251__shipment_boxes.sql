-- =============================================================================
-- V251 — Shipment boxes: one row per labelled box (<shipment no>-NNN), the unit vendor and co-loader
-- billing scans, weighs and bills (docs/superpowers/specs/2026-12-11-vendor-billing-design.md).
-- Rows are created on demand from the shipment's package count, so old shipments need no backfill.
-- =============================================================================
CREATE TABLE shipment_boxes (
    id          BINARY(16)    NOT NULL,
    company_id  BINARY(16)    NOT NULL,
    shipment_id BINARY(16)    NOT NULL,
    box_no      INT           NOT NULL,
    label       VARCHAR(80)   NOT NULL,
    actual_kg   DECIMAL(10,3) NULL,
    length_cm   DECIMAL(8,2)  NULL,
    width_cm    DECIMAL(8,2)  NULL,
    height_cm   DECIMAL(8,2)  NULL,
    weighed_at  TIMESTAMP(6)  NULL,
    weighed_by  BINARY(16)    NULL,
    status      VARCHAR(10)   NOT NULL DEFAULT 'ACTIVE',

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_shipment_box_no (shipment_id, box_no),
    KEY idx_shipment_box_label (company_id, label),
    CONSTRAINT fk_shipment_box_shipment FOREIGN KEY (shipment_id) REFERENCES shipments (id) ON DELETE RESTRICT,
    CONSTRAINT ck_shipment_box_no CHECK (box_no BETWEEN 1 AND 999),
    CONSTRAINT ck_shipment_box_status CHECK (status IN ('ACTIVE', 'REMOVED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'One row per labelled box of a shipment (vendor billing unit)';
