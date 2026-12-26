-- =============================================================================
-- V299 - Co-loader lanes: which co-loader carries what from one hub to another
--
-- co_loader_lanes: one lane per direction between two hubs. It is on trial until the office makes it live.
-- co_loader_lane_options: the primary and the backup co-loader of a lane with the terms agreed with each. What a trip
-- costs still comes from the co-loader's rate card (Vendor Billing); the rate here is what was agreed for the lane.
-- Trips are not stored: they are the manifests that went between the two hubs with one of the lane's co-loaders.
-- =============================================================================

CREATE TABLE co_loader_lanes (
    id          BINARY(16)   NOT NULL,
    company_id  BINARY(16)   NOT NULL,
    from_hub_id BINARY(16)   NOT NULL,
    to_hub_id   BINARY(16)   NOT NULL,
    -- AIRPORT | METRO | INDUSTRIAL
    lane_type   VARCHAR(12)  NOT NULL,
    -- TRIAL | LIVE | PAUSED
    status      VARCHAR(10)  NOT NULL DEFAULT 'TRIAL',
    trial_from  DATE         NOT NULL COMMENT 'India date; trips from this day count as trial trips',
    live_since  DATE         NULL,
    notes       VARCHAR(500) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_co_loader_lane (company_id, from_hub_id, to_hub_id, (IF(deleted, NULL, 1))),
    KEY idx_co_loader_lane_to (company_id, to_hub_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Hub to hub lanes run by co-loaders';

CREATE TABLE co_loader_lane_options (
    id             BINARY(16)    NOT NULL,
    company_id     BINARY(16)    NOT NULL,
    lane_id        BINARY(16)    NOT NULL,
    -- PRIMARY | BACKUP
    slot           VARCHAR(10)   NOT NULL,
    co_loader_id   BINARY(16)    NOT NULL,
    -- PER_KG | PER_TRIP
    rate_basis     VARCHAR(10)   NOT NULL,
    rate           DECIMAL(12,2) NOT NULL,
    min_kg         DECIMAL(10,2) NULL COMMENT 'Minimum load',
    transit_days   INT           NOT NULL COMMENT 'Calendar days from departure to arrival; 0 is the same day',
    departs_at     VARCHAR(5)    NOT NULL COMMENT 'India time, HH:mm',
    departure_days VARCHAR(30)   NULL COMMENT 'MON,WED,...; empty for every day',
    liability      VARCHAR(300)  NULL COMMENT 'What the co-loader pays for loss or damage',

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_co_loader_lane_option (lane_id, slot, (IF(deleted, NULL, 1))),
    CONSTRAINT fk_co_loader_lane_option_lane FOREIGN KEY (lane_id) REFERENCES co_loader_lanes (id) ON DELETE RESTRICT
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Primary and backup co-loader of a lane, with the agreed terms';

-- The scorecard reads the parcels of a manifest from the history: a parcel's own manifest_id moves on with it.
CREATE INDEX idx_shipment_status_history_manifest ON shipment_status_history (company_id, manifest_id);

INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'co-loader-lanes', 'Co-Loader Lanes', 'alt_route', '/masters/co-loader-lanes', NULL, 11, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'co-loader-lanes' OR (x.deleted = FALSE AND x.route = '/masters/co-loader-lanes'));
