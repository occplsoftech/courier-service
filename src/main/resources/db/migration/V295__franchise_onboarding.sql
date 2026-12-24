-- =============================================================================
-- V295 - Franchise module, part 2: onboarding steps and the website form's new answers
--
-- partner_application_steps: one row per onboarding step staff have worked on (screening ... go-live).
-- partner_applications: the agreed terms, and what the website form now asks. All optional: older applications and an
-- older copy of the form have none of it.
-- =============================================================================

ALTER TABLE partner_applications
    ADD COLUMN margin_percent       DECIMAL(5, 2)  NULL,
    ADD COLUMN deposit_amount       DECIMAL(12, 2) NULL,
    ADD COLUMN agreement_signed_on  DATE           NULL,
    ADD COLUMN agreement_valid_till DATE           NULL,
    -- AIRPORT | METRO | INDUSTRIAL
    ADD COLUMN area_type            VARCHAR(20)    NULL,
    ADD COLUMN industry_served      VARCHAR(150)   NULL,
    ADD COLUMN nearest_airport      VARCHAR(100)   NULL,
    ADD COLUMN airport_distance_km  INT            NULL,
    ADD COLUMN existing_tie_ups     VARCHAR(500)   NULL,
    ADD COLUMN shipments_per_day    INT            NULL,
    ADD COLUMN key_shippers         VARCHAR(500)   NULL,
    ADD COLUMN map_link             VARCHAR(500)   NULL,
    ADD COLUMN lead_source          VARCHAR(40)    NULL;

CREATE TABLE partner_application_steps (
    id             BINARY(16) NOT NULL,
    company_id     BINARY(16) NOT NULL,
    application_id BINARY(16) NOT NULL,

    -- SCREENING | INTERVIEW | COMMERCIAL_TERMS | KYC_SITE_CHECK | AGREEMENT | TRAINING | RATE_CARD | GO_LIVE
    step          VARCHAR(20)   NOT NULL,
    -- Codes of the ticked checklist items, comma separated.
    checked_items VARCHAR(500)  NULL,
    scheduled_at  TIMESTAMP(6)  NULL,
    note          VARCHAR(1000) NULL,
    -- Both null until the step is finished.
    completed_at  TIMESTAMP(6)  NULL,
    completed_by  BINARY(16)    NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_partner_app_step (company_id, application_id, step, (IF(deleted, NULL, 1)))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Franchise onboarding: progress of each step';
