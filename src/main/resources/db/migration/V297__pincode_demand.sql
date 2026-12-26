-- =============================================================================
-- V297 - Franchise module, part 4: demand for PIN codes that are not served
--
-- pincode_demand_hits: who asked for a delivery PIN code, area or service we do not serve, and on which day. One row per
-- asker, day, PIN code, area and product, however often they priced it that day. unserviceable_requests (V166) keeps the
-- running totals.
-- pincode_plans: what the office decided for such a PIN code: switch it on from a date with a branch, or keep watching.
-- =============================================================================

CREATE TABLE pincode_demand_hits (
    id          BINARY(16)  NOT NULL,
    company_id  BINARY(16)  NOT NULL,
    asked_on    DATE        NOT NULL COMMENT 'India date',
    pincode     VARCHAR(6)  NOT NULL,
    area_key    VARCHAR(36) NOT NULL DEFAULT '' COMMENT 'Area id, empty for the whole PIN code',
    product     VARCHAR(20) NOT NULL DEFAULT 'ANY' COMMENT 'ANY or a delivery network: DOCUMENT, SURFACE, AIR...',
    -- STAFF | PORTAL | WEBSITE | API
    source      VARCHAR(10) NOT NULL,
    asker_key   VARCHAR(40) NOT NULL COMMENT 'C + customer, U + user, V + a website visitor (random, not traceable)',
    customer_id BINARY(16)  NULL,
    user_id     BINARY(16)  NULL,
    branch_id   BINARY(16)  NULL,
    created_at  TIMESTAMP(6) NOT NULL,

    PRIMARY KEY (id),
    UNIQUE KEY uk_pincode_demand_hit (company_id, asked_on, pincode, asker_key, product, area_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Each day someone asked for a PIN code that is not served';

CREATE TABLE pincode_plans (
    id          BINARY(16)   NOT NULL,
    company_id  BINARY(16)   NOT NULL,
    pincode     VARCHAR(6)   NOT NULL,
    -- PLANNED (switched on at starts_on) | WATCH | DONE | FAILED
    status      VARCHAR(10)  NOT NULL,
    branch_id   BINARY(16)   NULL,
    starts_on   DATE         NULL,
    note        VARCHAR(300) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_pincode_plan (company_id, pincode, (IF(deleted, NULL, 1))),
    KEY idx_pincode_plan_due (status, starts_on)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Decision for a PIN code that is not served: switch on or watch';
