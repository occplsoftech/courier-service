-- =============================================================================
-- V221 - Partner Applications ("Join with us", phase 1: franchise partners)
--
-- The public website's "Join with us" form. A visitor verifies their mobile with a one-time code and applies to
-- become a franchise partner (Super / Booking / Delivery). Applications land under the one company the website
-- belongs to (app.partner-applications.company-code) and are worked in the admin app: status, notes, history.
-- No identity documents are taken here: Aadhaar, PAN etc. come later through the KYC module, only for
-- shortlisted applicants.
--
-- New permissions PARTNER_APPLICATION_READ / _UPDATE (DefaultPermissionCatalog: module PARTNER_APPLICATION),
-- granted to every existing company's COMPANY_ADMIN role (shape follows V213). Companies created from now on
-- get them from DefaultRoleCatalog (COMPANY_ADMIN holds every company permission).
-- =============================================================================

CREATE TABLE partner_applications (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NOT NULL,

    -- FR-000123: per company, from partner_application_sequences.
    reference_no VARCHAR(20) NOT NULL,
    -- FRANCHISE (phase 1); RIDER / BUSINESS_CLIENT later.
    kind   VARCHAR(20) NOT NULL,
    -- NEW | CONTACTED | SHORTLISTED | KYC_SUBMITTED | APPROVED | ON_HOLD | REJECTED
    status VARCHAR(20) NOT NULL,
    -- SUPER | BOOKING | DELIVERY (franchise only)
    franchise_type VARCHAR(20) NULL,

    owner_name VARCHAR(150) NOT NULL,
    firm_name  VARCHAR(150) NULL,
    mobile     VARCHAR(15)  NOT NULL,
    whatsapp   VARCHAR(15)  NULL,
    email      VARCHAR(255) NULL,

    office_pincode  VARCHAR(6)   NULL,
    office_area     VARCHAR(150) NULL,
    office_city     VARCHAR(150) NULL,
    office_district VARCHAR(150) NULL,
    office_state    VARCHAR(150) NULL,
    office_address  VARCHAR(500) NULL,

    business_experience   VARCHAR(40) NULL,
    logistics_experience  BOOLEAN     NULL,
    monthly_turnover      VARCHAR(40) NULL,
    gst_number            VARCHAR(15) NULL,
    udyam_number          VARCHAR(30) NULL,

    mobile_verified_at TIMESTAMP(6) NOT NULL,
    consent_at         TIMESTAMP(6) NOT NULL,
    source_ip          VARCHAR(45)  NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_partner_app_reference (company_id, reference_no),
    KEY idx_partner_app_company_status (company_id, status),
    KEY idx_partner_app_company_mobile (company_id, mobile),
    KEY idx_partner_app_company_created (company_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Join with us: applications from the public website';

-- One row per PIN code the applicant says they can serve, with the services offered there.
CREATE TABLE partner_application_pincodes (
    id             BINARY(16) NOT NULL,
    company_id     BINARY(16) NOT NULL,
    application_id BINARY(16) NOT NULL,

    pincode  VARCHAR(6)   NOT NULL,
    area     VARCHAR(150) NULL,
    district VARCHAR(150) NULL,
    state    VARCHAR(150) NULL,
    -- Comma-separated: DOCUMENT, PARCEL, REVERSE_PICKUP
    services VARCHAR(100) NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_partner_app_pin_application (company_id, application_id),
    KEY idx_partner_app_pin_pincode (company_id, pincode)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Join with us: serviceable PIN codes per application';

-- Timeline: submitted, each status change, each note. Append-only.
CREATE TABLE partner_application_history (
    id             BINARY(16) NOT NULL,
    company_id     BINARY(16) NOT NULL,
    application_id BINARY(16) NOT NULL,

    -- SUBMITTED | STATUS_CHANGED | NOTE
    action      VARCHAR(20)   NOT NULL,
    from_status VARCHAR(20)   NULL,
    to_status   VARCHAR(20)   NULL,
    note        VARCHAR(1000) NULL,
    -- Null for the applicant's own submission.
    changed_by_user_id BINARY(16) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_partner_app_history_application (company_id, application_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Join with us: application timeline';

-- One-time codes for the applicant's mobile. Only the BCrypt hash is stored.
CREATE TABLE partner_application_otps (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NOT NULL,

    mobile      VARCHAR(15)  NOT NULL,
    code_hash   VARCHAR(100) NOT NULL,
    expires_at  TIMESTAMP(6) NOT NULL,
    attempts    INT          NOT NULL DEFAULT 0,
    consumed_at TIMESTAMP(6) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_partner_app_otp_mobile (company_id, mobile, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Join with us: mobile one-time codes';

CREATE TABLE partner_application_sequences (
    company_id     BINARY(16) NOT NULL,
    sequence_value BIGINT NOT NULL,
    PRIMARY KEY (company_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Join with us: per-company reference-number counter';

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'PARTNER_APPLICATION_READ', 'View Partner Applications', 'PARTNER_APPLICATION',
       'partner-application', 'READ', 2080, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'PARTNER_APPLICATION_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'PARTNER_APPLICATION_UPDATE', 'Update Partner Applications', 'PARTNER_APPLICATION',
       'partner-application', 'UPDATE', 2081, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'PARTNER_APPLICATION_UPDATE');

-- A deliberately removed grant (soft-deleted row) is left alone: NOT EXISTS does not look at `deleted`.
INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code IN ('PARTNER_APPLICATION_READ', 'PARTNER_APPLICATION_UPDATE') AND p.deleted = 0
WHERE r.role_code = 'COMPANY_ADMIN' AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);
