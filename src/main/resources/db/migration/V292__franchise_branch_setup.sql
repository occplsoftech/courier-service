-- =============================================================================
-- V292 - Franchise module, part 1: from application to branch
--
-- partner_applications: who owns the franchise, its location tier, and the branch made from it.
-- franchise_service_areas: what a franchise offers at each PIN code, with its two cut-off times. Kept apart from
-- branch_pincode_mapping, which allows one branch per PIN code and picks the delivery branch: a booking and a delivery
-- franchise can share a PIN code here.
-- branch_pincode_mapping: a PIN code taken off one branch can be given to another. The unique key also counted removed
-- (soft-deleted) rows, so the second branch was refused; now it counts only live ones.
-- =============================================================================

ALTER TABLE partner_applications
    -- SELF (the company's own) | OTHER (an outside owner)
    ADD COLUMN ownership     VARCHAR(10) NOT NULL DEFAULT 'OTHER' AFTER franchise_type,
    -- TIER_1 (airport) | TIER_2 (metro) | TIER_3 (industrial belt)
    ADD COLUMN location_tier VARCHAR(10) NULL AFTER ownership,
    -- The branch created from this application.
    ADD COLUMN branch_id     BINARY(16)  NULL AFTER location_tier,
    ADD UNIQUE KEY uk_partner_app_branch (company_id, branch_id);

CREATE TABLE franchise_service_areas (
    id             BINARY(16) NOT NULL,
    company_id     BINARY(16) NOT NULL,
    application_id BINARY(16) NOT NULL,
    branch_id      BINARY(16) NOT NULL,
    pincode_id     BINARY(16) NOT NULL,

    pincode            VARCHAR(6)  NOT NULL,
    -- DOCUMENT (Premium / Document) | PARCEL (Non-document) | REVERSE_PICKUP
    service            VARCHAR(20) NOT NULL,
    first_cutoff_time  TIME        NOT NULL,
    second_cutoff_time TIME        NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_franchise_service_area (company_id, branch_id, pincode_id, service, (IF(deleted, NULL, 1))),
    KEY idx_franchise_service_area_pincode (company_id, pincode)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Franchise: services and cut-off times per PIN code';

ALTER TABLE branch_pincode_mapping
    ADD UNIQUE KEY uk_branch_pincode_live (company_id, pincode_id, (IF(deleted, NULL, 1))),
    DROP KEY uk_branch_pincode_pincode;
