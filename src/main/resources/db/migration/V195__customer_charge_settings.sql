-- =============================================================================
-- V195 — Charges Master: per-customer settings and per-service-type overrides (old business customers' charges)
--
-- 1. booking_charge_rates.service_type_id: a business customer's override may be for one service type (Premium,
--    Cargo...). NULL = All Modes. A booking looks for: customer + its service type, then customer + All Modes, then the
--    company's own row.
-- 2. Three more clerk-ticked charges: INSURANCE, APPOINTMENT, TO_PAY (seeded inactive at 0 for every company).
-- 3. customer_booking_settings: what is applied automatically on a business customer's booking, per service type
--    (NULL = All Modes). A NULL field = not set here: the All Modes row's, else the system's own rule.
--      fuel_percent / fuel_on   Fuel surcharge: % of FREIGHT, or of the TOTAL (freight + every other charge, before GST)
--      fov_*                    FOV: fov_percent of the value up to fov_value_limit, fov_percent_above on the rest,
--                               at least fov_min (no limit: fov_percent of the whole value). Replaces 0.2% / min 100.
--      cft_surface / cft_air    Volumetric divisor: kg = L x W x H (cm) / CFT. Air for Air / Air Cargo service types.
--      cod_slabs                [{"from":1,"to":100,"percent":10},...]: COD % by the COD amount.
-- Nothing is ever physically removed: a reset is a soft delete.
-- =============================================================================

ALTER TABLE booking_charge_rates
    ADD COLUMN service_type_id BINARY(16) NULL AFTER customer_id,
    DROP CHECK ck_booking_charge_code;

ALTER TABLE booking_charge_rates
    ADD CONSTRAINT ck_booking_charge_code CHECK (charge_code IN
        ('HANDLING', 'PICKUP', 'DELIVERY', 'AWB', 'GREEN_TAX', 'REVERSE_PICKUP', 'COD', 'OTHER',
         'INSURANCE', 'APPOINTMENT', 'TO_PAY')),
    ADD CONSTRAINT ck_booking_charge_service_type CHECK (service_type_id IS NULL OR customer_id IS NOT NULL);

INSERT INTO booking_charge_rates (id, company_id, customer_id, service_type_id, charge_code, calc_method, charge_value,
                                  min_amount, active, created_at, updated_at)
SELECT UNHEX(REPLACE(UUID(), '-', '')), c.company_id, NULL, NULL, k.code, 'FIXED', 0, NULL, FALSE,
       CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
FROM companies c
CROSS JOIN (SELECT 'INSURANCE' AS code UNION ALL SELECT 'APPOINTMENT' UNION ALL SELECT 'TO_PAY') k;

CREATE TABLE customer_booking_settings (
    id              BINARY(16)     NOT NULL,
    company_id      BINARY(16)     NOT NULL,
    customer_id     BINARY(16)     NOT NULL,
    service_type_id BINARY(16)     NULL,

    fuel_percent      DECIMAL(6, 3)  NULL,
    fuel_on           VARCHAR(10)    NULL,
    fov_percent       DECIMAL(6, 3)  NULL,
    fov_value_limit   DECIMAL(14, 2) NULL,
    fov_percent_above DECIMAL(6, 3)  NULL,
    fov_min           DECIMAL(12, 2) NULL,
    cft_surface       INT            NULL,
    cft_air           INT            NULL,
    cod_slabs         JSON           NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_customer_booking_settings (company_id, customer_id, service_type_id),
    CONSTRAINT ck_cbs_fuel_on CHECK (fuel_on IS NULL OR fuel_on IN ('FREIGHT', 'TOTAL')),
    CONSTRAINT ck_cbs_percents CHECK ((fuel_percent IS NULL OR fuel_percent BETWEEN 0 AND 100)
        AND (fov_percent IS NULL OR fov_percent BETWEEN 0 AND 100)
        AND (fov_percent_above IS NULL OR fov_percent_above BETWEEN 0 AND 100)),
    CONSTRAINT ck_cbs_amounts CHECK ((fov_value_limit IS NULL OR fov_value_limit >= 0) AND (fov_min IS NULL OR fov_min >= 0)),
    CONSTRAINT ck_cbs_cft CHECK ((cft_surface IS NULL OR cft_surface > 0) AND (cft_air IS NULL OR cft_air > 0))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Charges Master: fuel, FOV, CFT and COD slabs a business customer pays, per service type';
