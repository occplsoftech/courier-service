-- =============================================================================
-- V266 — Shipway courier per delivery user.
--
-- Some companies forward shipments by putting them on a DRS for a delivery user named after the courier
-- (e.g. "Dns Bluedart") instead of a co-loader. shipway_user_couriers says which Shipway courier (Carrier Id) such a
-- user stands for, so those DRS rows are tracked through Shipway like co-loader rows. One row per user; removing the
-- courier deletes the row.
-- shipway_tracking.assignee_id: the co-loader or user a shipment was registered for; a row given to someone else is
--   registered again (or stopped), never applied under the new holder.
-- =============================================================================

CREATE TABLE shipway_user_couriers (
    id           BINARY(16)  NOT NULL,
    company_id   BINARY(16)  NOT NULL,
    user_id      BINARY(16)  NOT NULL,
    carrier_id   INT         NOT NULL,
    carrier_name VARCHAR(80) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_shipway_user_couriers_company_user (company_id, user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Shipway courier a delivery user stands for';

ALTER TABLE shipway_tracking
    ADD COLUMN assignee_id BINARY(16) NULL AFTER drs_number;
