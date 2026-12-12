-- =============================================================================
-- V254 — Partner rate cards (vendor billing phase 2; docs/superpowers/specs/2026-12-11-vendor-billing-design.md).
-- One card per partner and role, versioned. Drafts are edited; a card prices parcels only once approved, and an
-- approved card is never edited: a change is a new version, whose approval closes the previous one the day before.
-- Lines price one leg on one lane; slabs belong to SLAB_KG lines; add-ons and to-pay shares belong to the card.
-- City and district ids point at the shared geography (owned by the platform company): no foreign key, as with
-- pdp_rate_cards.district_id.
-- =============================================================================
CREATE TABLE rate_cards (
    id                 BINARY(16)    NOT NULL,
    company_id         BINARY(16)    NOT NULL,
    partner_id         BINARY(16)    NOT NULL,
    partner_role       VARCHAR(10)   NOT NULL COMMENT 'VENDOR or CO_LOADER',
    card_version       INT           NOT NULL,
    valid_from         DATE          NOT NULL,
    valid_to           DATE          NULL COMMENT 'NULL = open-ended',
    billing_unit       VARCHAR(12)   NOT NULL DEFAULT 'SHIPMENT_LR',
    weight_type        VARCHAR(10)   NOT NULL DEFAULT 'CHARGEABLE',
    volumetric_divisor DECIMAL(10,2) NULL COMMENT 'cm3 per kg, e.g. 4500 or 5000',
    cft_factor         DECIMAL(8,3)  NULL COMMENT 'kg per cubic foot; used instead of the divisor when set',
    compare_level      VARCHAR(5)    NOT NULL DEFAULT 'PIECE',
    rounding_step      DECIMAL(5,3)  NOT NULL DEFAULT 1,
    gst_type           VARCHAR(10)   NOT NULL DEFAULT 'NONE',
    gst_rate           DECIMAL(5,2)  NOT NULL DEFAULT 0,
    status             VARCHAR(20)   NOT NULL DEFAULT 'DRAFT',
    source             VARCHAR(20)   NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL, NEW_VERSION or PDP_COPY',
    previous_card_id   BINARY(16)    NULL,
    notes              VARCHAR(500)  NULL,
    submitted_at       TIMESTAMP(6)  NULL,
    submitted_by       BINARY(16)    NULL,
    approved_at        TIMESTAMP(6)  NULL,
    approved_by        BINARY(16)    NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_rate_card_version (company_id, partner_id, partner_role, card_version),
    KEY idx_rate_card_lookup (company_id, partner_id, partner_role, status, valid_from),
    CONSTRAINT fk_rate_card_partner FOREIGN KEY (partner_id) REFERENCES billing_partners (id) ON DELETE RESTRICT,
    CONSTRAINT ck_rate_card_role CHECK (partner_role IN ('VENDOR', 'CO_LOADER')),
    CONSTRAINT ck_rate_card_status CHECK (status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'RETIRED')),
    CONSTRAINT ck_rate_card_dates CHECK (valid_to IS NULL OR valid_to >= valid_from),
    CONSTRAINT ck_rate_card_step CHECK (rounding_step > 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'A billing partner''s rate card for one role (vendor or co-loader), versioned';

CREATE TABLE rate_lines (
    id               BINARY(16)    NOT NULL,
    company_id       BINARY(16)    NOT NULL,
    card_id          BINARY(16)    NOT NULL,
    sort_no          INT           NOT NULL,
    leg              VARCHAR(15)   NOT NULL,
    dest_pincodes    VARCHAR(2000) NULL COMMENT 'comma-separated destination pincodes (a pincode group)',
    origin_city_id   BINARY(16)    NULL,
    dest_city_id     BINARY(16)    NULL,
    dest_district_id BINARY(16)    NULL,
    dest_zone        VARCHAR(50)   NULL,
    lane_label       VARCHAR(200)  NULL COMMENT 'the lane in words, kept as it read when saved',
    basis            VARCHAR(20)   NOT NULL,
    rate             DECIMAL(12,2) NULL,
    box_rate         DECIMAL(12,2) NULL,
    min_kg           DECIMAL(10,3) NULL,
    min_charge       DECIMAL(12,2) NULL,
    excess_rate      DECIMAL(12,2) NULL,
    base_amount      DECIMAL(12,2) NULL,
    base_kg          DECIMAL(10,3) NULL,
    extra_kg_step    DECIMAL(10,3) NULL,
    pct              DECIMAL(7,3)  NULL COMMENT 'percent, e.g. 0.2 or 100',
    fallback_basis   VARCHAR(20)   NULL,
    fallback_rate    DECIMAL(12,2) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_rate_line_card (company_id, card_id, sort_no),
    CONSTRAINT fk_rate_line_card FOREIGN KEY (card_id) REFERENCES rate_cards (id) ON DELETE RESTRICT,
    CONSTRAINT ck_rate_line_leg CHECK (leg IN ('FIRST_MILE', 'LINEHAUL', 'LAST_MILE', 'RTO', 'REVERSE_PICKUP'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'One leg on one lane of a rate card, with its basis and numbers';

CREATE TABLE rate_slabs (
    id         BINARY(16)    NOT NULL,
    company_id BINARY(16)    NOT NULL,
    line_id    BINARY(16)    NOT NULL,
    from_kg    DECIMAL(10,3) NOT NULL,
    to_kg      DECIMAL(10,3) NULL COMMENT 'exclusive; NULL = no upper end',
    rate       DECIMAL(12,2) NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_rate_slab_line (company_id, line_id),
    CONSTRAINT fk_rate_slab_line FOREIGN KEY (line_id) REFERENCES rate_lines (id) ON DELETE RESTRICT,
    CONSTRAINT ck_rate_slab CHECK (from_kg >= 0 AND (to_kg IS NULL OR to_kg > from_kg) AND rate >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Weight slabs of a SLAB_KG rate line';

CREATE TABLE rate_addons (
    id         BINARY(16)    NOT NULL,
    company_id BINARY(16)    NOT NULL,
    card_id    BINARY(16)    NOT NULL,
    leg        VARCHAR(15)   NULL COMMENT 'NULL = every leg except FREE lines',
    code       VARCHAR(15)   NOT NULL,
    calc       VARCHAR(15)   NOT NULL,
    value      DECIMAL(12,3) NOT NULL,
    min_value  DECIMAL(12,2) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_rate_addon_card (company_id, card_id),
    CONSTRAINT fk_rate_addon_card FOREIGN KEY (card_id) REFERENCES rate_cards (id) ON DELETE RESTRICT,
    CONSTRAINT ck_rate_addon_value CHECK (value >= 0 AND (min_value IS NULL OR min_value >= 0))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Add-ons of a rate card: docket, fuel, ODA, handling and the like';

CREATE TABLE rate_collection_shares (
    id               BINARY(16)   NOT NULL,
    company_id       BINARY(16)   NOT NULL,
    card_id          BINARY(16)   NOT NULL,
    component        VARCHAR(15)  NOT NULL,
    vendor_share_pct DECIMAL(5,2) NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_rate_share (card_id, component),
    KEY idx_rate_share_company (company_id),
    CONSTRAINT fk_rate_share_card FOREIGN KEY (card_id) REFERENCES rate_cards (id) ON DELETE RESTRICT,
    CONSTRAINT ck_rate_share CHECK (vendor_share_pct >= 0 AND vendor_share_pct <= 100)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'The vendor''s share of each to-pay / COD amount it collects (used from phase 5)';
