-- =============================================================================
-- V253 — Billing partners: the payee behind a delivery vendor (a Pickup-Delivery Partner branch), a co-loader,
-- or both, with its tax, TDS and bank details (docs/superpowers/specs/2026-12-11-vendor-billing-design.md).
-- Operations keep using branches and co-loaders; billing looks up the partner linked to them.
-- Seeded with one partner per PDP branch and per co-loader; a PDP branch and a co-loader with the same
-- name (ignoring case and spaces) in one company become one partner holding both roles.
-- =============================================================================
CREATE TABLE billing_partners (
    id                     BINARY(16)    NOT NULL,
    company_id             BINARY(16)    NOT NULL,
    name                   VARCHAR(150)  NOT NULL,
    name_key               VARCHAR(150)  NOT NULL COMMENT 'name lower-cased without spaces, for uniqueness',
    status                 VARCHAR(10)   NOT NULL DEFAULT 'ACTIVE',
    vendor_branch_id       BINARY(16)    NULL COMMENT 'The Pickup-Delivery Partner branch: the vendor role',
    co_loader_id           BINARY(16)    NULL COMMENT 'The co-loader: the co-loader role',
    contact_person         VARCHAR(150)  NULL,
    mobile                 VARCHAR(20)   NULL,
    email                  VARCHAR(255)  NULL,
    city                   VARCHAR(100)  NULL,
    pickup_from_office     BOOLEAN       NOT NULL DEFAULT FALSE,
    credit_days            INT           NOT NULL DEFAULT 30,
    notes                  VARCHAR(500)  NULL,

    gstin                  VARCHAR(15)   NULL,
    vendor_gst_type        VARCHAR(10)   NOT NULL DEFAULT 'NONE',
    vendor_gst_rate        DECIMAL(5,2)  NOT NULL DEFAULT 0,
    coloader_gst_type      VARCHAR(10)   NOT NULL DEFAULT 'NONE',
    coloader_gst_rate      DECIMAL(5,2)  NOT NULL DEFAULT 0,

    pan                    VARCHAR(10)   NULL,
    constitution           VARCHAR(12)   NULL,
    tds_section            VARCHAR(20)   NOT NULL DEFAULT '194C',
    tds_rate               DECIMAL(5,2)  NULL COMMENT 'NULL = from constitution (1% individual/HUF, 2% others; 20% without PAN)',
    tds_single_threshold   DECIMAL(12,2) NOT NULL DEFAULT 30000,
    tds_annual_threshold   DECIMAL(12,2) NOT NULL DEFAULT 100000,
    tds_exempt             BOOLEAN       NOT NULL DEFAULT FALSE,
    tds_exempt_reason      VARCHAR(300)  NULL,

    carry_negative_balance BOOLEAN       NOT NULL DEFAULT TRUE,
    bank_review_required   BOOLEAN       NOT NULL DEFAULT FALSE,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_billing_partner_name (company_id, name_key),
    UNIQUE KEY uk_billing_partner_vendor (company_id, vendor_branch_id),
    UNIQUE KEY uk_billing_partner_coloader (company_id, co_loader_id),
    KEY idx_billing_partner_mobile (company_id, mobile),
    CONSTRAINT fk_billing_partner_vendor FOREIGN KEY (vendor_branch_id) REFERENCES branches (id) ON DELETE RESTRICT,
    CONSTRAINT fk_billing_partner_coloader FOREIGN KEY (co_loader_id) REFERENCES co_loaders (id) ON DELETE RESTRICT,
    CONSTRAINT ck_billing_partner_status CHECK (status IN ('ACTIVE', 'INACTIVE')),
    CONSTRAINT ck_billing_partner_vendor_gst CHECK (vendor_gst_type IN ('NONE', 'RCM', 'FORWARD')),
    CONSTRAINT ck_billing_partner_coloader_gst CHECK (coloader_gst_type IN ('NONE', 'RCM', 'FORWARD')),
    CONSTRAINT ck_billing_partner_constitution CHECK (constitution IS NULL OR constitution IN ('INDIVIDUAL', 'HUF', 'FIRM', 'COMPANY', 'OTHER')),
    CONSTRAINT ck_billing_partner_credit_days CHECK (credit_days BETWEEN 0 AND 365)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'The payee behind a vendor branch and/or co-loader: tax, TDS, bank, credit days';

CREATE TABLE billing_partner_banks (
    id             BINARY(16)   NOT NULL,
    company_id     BINARY(16)   NOT NULL,
    partner_id     BINARY(16)   NOT NULL,
    account_holder VARCHAR(150) NOT NULL,
    account_number VARCHAR(34)  NOT NULL,
    ifsc           VARCHAR(11)  NOT NULL,
    bank_name      VARCHAR(150) NULL,
    status         VARCHAR(10)  NOT NULL DEFAULT 'PENDING',
    decided_at     TIMESTAMP(6) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_billing_partner_bank_partner (company_id, partner_id, status),
    CONSTRAINT fk_billing_partner_bank_partner FOREIGN KEY (partner_id) REFERENCES billing_partners (id) ON DELETE RESTRICT,
    CONSTRAINT ck_billing_partner_bank_status CHECK (status IN ('PENDING', 'ACTIVE', 'REJECTED', 'REPLACED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Payout bank accounts of a billing partner; PENDING until approved, one ACTIVE at a time';

-- ---- seed: one partner per Pickup-Delivery Partner branch -------------------------------------------------
-- Two PDP branches with the same name in a company: the later ones get their branch code appended.
INSERT INTO billing_partners (id, company_id, name, name_key, status, vendor_branch_id, mobile, email, city,
                              gstin, vendor_gst_type, vendor_gst_rate, pan, created_at, updated_at)
SELECT UUID_TO_BIN(UUID()), b.company_id, LEFT(b.partner_name, 150),
       LEFT(LOWER(REPLACE(b.partner_name, ' ', '')), 150),
       IF(b.status = 'ACTIVE', 'ACTIVE', 'INACTIVE'), b.id, b.mobile, b.email, b.city,
       NULLIF(TRIM(b.gst_number), ''),
       IF(NULLIF(TRIM(b.gst_number), '') IS NULL, 'NONE', 'FORWARD'),
       IF(NULLIF(TRIM(b.gst_number), '') IS NULL, 0, COALESCE(b.gst_percentage, 0)),
       NULLIF(TRIM(b.pan_number), ''), NOW(6), NOW(6)
FROM (SELECT br.*,
             IF(ROW_NUMBER() OVER (PARTITION BY br.company_id, LOWER(REPLACE(br.branch_name, ' ', ''))
                                   ORDER BY br.created_at, br.branch_code) = 1,
                TRIM(br.branch_name), CONCAT(TRIM(br.branch_name), ' (', br.branch_code, ')')) AS partner_name
      FROM branches br
      WHERE br.branch_type = 'PICKUP_DELIVERY_PARTNER' AND br.deleted = FALSE) b;

-- ---- co-loaders with the same name as a seeded vendor partner: the same company, both roles --------------
UPDATE billing_partners p
    JOIN co_loaders c ON c.company_id = p.company_id AND c.deleted = FALSE
                     AND LOWER(REPLACE(TRIM(c.name), ' ', '')) = p.name_key
SET p.co_loader_id   = c.id,
    p.contact_person = COALESCE(p.contact_person, c.contact_person),
    p.mobile         = COALESCE(p.mobile, c.phone)
WHERE p.co_loader_id IS NULL;

-- ---- every other co-loader: a partner of its own -----------------------------------------------------------
INSERT INTO billing_partners (id, company_id, name, name_key, status, co_loader_id, contact_person, mobile,
                              notes, created_at, updated_at)
SELECT UUID_TO_BIN(UUID()), c.company_id, LEFT(TRIM(c.name), 150), LEFT(LOWER(REPLACE(TRIM(c.name), ' ', '')), 150),
       IF(c.active, 'ACTIVE', 'INACTIVE'), c.id, c.contact_person, c.phone, c.notes, NOW(6), NOW(6)
FROM co_loaders c
WHERE c.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM billing_partners p WHERE p.company_id = c.company_id AND p.co_loader_id = c.id)
  AND NOT EXISTS (SELECT 1 FROM billing_partners p WHERE p.company_id = c.company_id
                                                   AND p.name_key = LOWER(REPLACE(TRIM(c.name), ' ', '')));
