-- =============================================================================
-- V263 — Partner status from Shipway.
--
-- co_loaders.shipway_carrier_*: which Shipway courier (Carrier Id) a co-loader is, so the shipments handed to it on a DRS
--   can be tracked through the company's Shipway account by their forwarding number.
-- shipway_tracking: one row per tracked shipment: the forwarding number registered with Shipway, the partner's latest
--   status, when it is next asked about, and why tracking stopped.
-- =============================================================================

ALTER TABLE co_loaders
    ADD COLUMN shipway_carrier_id   INT         NULL AFTER active,
    ADD COLUMN shipway_carrier_name VARCHAR(80) NULL AFTER shipway_carrier_id;

CREATE TABLE shipway_tracking (
    id             BINARY(16)   NOT NULL,
    company_id     BINARY(16)   NOT NULL,
    shipment_id    BINARY(16)   NOT NULL,
    awb            VARCHAR(80)  NOT NULL,
    carrier_id     INT          NOT NULL,
    order_id       VARCHAR(40)  NOT NULL,
    courier        VARCHAR(80)  NULL,
    drs_number     VARCHAR(60)  NULL,
    registered_at  TIMESTAMP(6) NULL,
    push_error     VARCHAR(255) NULL,
    status_code    VARCHAR(10)  NULL,
    status_text    VARCHAR(255) NULL,
    status_at      VARCHAR(40)  NULL,
    checked_at     TIMESTAMP(6) NULL,
    next_check_at  TIMESTAMP(6) NULL,
    outcome        VARCHAR(12)  NOT NULL DEFAULT 'NONE',
    stopped_reason VARCHAR(40)  NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_shipway_tracking_company_shipment (company_id, shipment_id),
    KEY idx_shipway_tracking_due (company_id, stopped_reason, next_check_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Forwarded shipments tracked through Shipway';
