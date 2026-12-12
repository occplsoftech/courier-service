-- =============================================================================
-- V255 — Partner cost lines (vendor billing phase 3; docs/superpowers/specs/2026-12-11-vendor-billing-design.md).
-- A cost line is what we owe one partner for one unit of work on one leg, priced at the handover with the partner's
-- approved rate card and then frozen: a later card never changes it. Corrections are notes (phase 4); a cancelled
-- pickup or delivery reverses its line. A line that can't be priced yet (no partner record, no approved card, no lane)
-- is written UNPRICED with the reason, and is priced once that is fixed.
--
-- cost_line_boxes links each line to the boxes it pays for, with each box's billed kg and its share of the amount
-- (a manifest-LR cost split by billed kg). `live` is 1 while the line counts and NULL once reversed, so the unique key
-- stops a box being billed twice on the same leg and segment while letting a reversed line be replaced.
-- `segment_id` is the manifest for linehaul (each hop is its own charge) and the shipment otherwise.
-- =============================================================================
CREATE TABLE cost_lines (
    id               BINARY(16)    NOT NULL,
    company_id       BINARY(16)    NOT NULL,
    partner_id       BINARY(16)    NULL COMMENT 'Null until a billing partner exists for the vendor branch or co-loader',
    partner_role     VARCHAR(10)   NOT NULL COMMENT 'VENDOR or CO_LOADER',
    vendor_branch_id BINARY(16)    NULL COMMENT 'The PDP branch that did the work (vendor role)',
    co_loader_id     BINARY(16)    NULL COMMENT 'The co-loader that did the work (co-loader role)',
    leg              VARCHAR(15)   NOT NULL,
    source_type      VARCHAR(20)   NOT NULL COMMENT 'MANIFEST_DISPATCH, DELIVERY or PICKUP: the event that wrote it',
    source_id        BINARY(16)    NOT NULL COMMENT 'Manifest, shipment or pickup id',
    unit_type        VARCHAR(10)   NOT NULL COMMENT 'MANIFEST (one manifest LR) or SHIPMENT',
    unit_id          BINARY(16)    NOT NULL,
    unit_ref         VARCHAR(60)   NOT NULL COMMENT 'Manifest number or AWB, for people',
    segment_id       BINARY(16)    NOT NULL,
    attempt          INT           NOT NULL DEFAULT 1,
    event_date       DATE          NOT NULL COMMENT 'Handover date (India): picks the card and the statement month',
    status           VARCHAR(10)   NOT NULL COMMENT 'PRICED, UNPRICED or REVERSED',
    reason           VARCHAR(500)  NULL COMMENT 'Why it is unpriced, or why it was reversed',

    card_id          BINARY(16)    NULL,
    card_version     INT           NULL,
    rate_line_id     BINARY(16)    NULL,
    lane_label       VARCHAR(255)  NULL,
    basis            VARCHAR(20)   NULL,
    billed_kg        DECIMAL(10,3) NULL,
    boxes            INT           NULL,
    freight          DECIMAL(12,2) NULL,
    addons_total     DECIMAL(12,2) NULL,
    taxable          DECIMAL(12,2) NULL COMMENT 'Freight + add-ons',
    gst_type         VARCHAR(10)   NULL COMMENT 'NONE, RCM (we pay; never paid to the partner) or FORWARD',
    gst_rate         DECIMAL(5,2)  NULL,
    gst_amount       DECIMAL(12,2) NULL,
    addons_json      TEXT          NULL COMMENT 'Add-on amounts: [{code, amount, working}]',
    working          TEXT          NULL COMMENT 'Each step of the pricing, one per line',

    statement_id     BINARY(16)    NULL COMMENT 'Set in phase 4 when a statement takes it',
    priced_at        TIMESTAMP(6)  NULL,
    reversed_at      TIMESTAMP(6)  NULL,
    reversed_by      BINARY(16)    NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_cost_line_unit (company_id, leg, unit_type, unit_id, segment_id, attempt),
    KEY idx_cost_line_partner (company_id, partner_id, status, event_date),
    KEY idx_cost_line_status (company_id, status, event_date),
    KEY idx_cost_line_source (company_id, source_type, source_id),
    CONSTRAINT fk_cost_line_partner FOREIGN KEY (partner_id) REFERENCES billing_partners (id) ON DELETE RESTRICT,
    CONSTRAINT ck_cost_line_role CHECK (partner_role IN ('VENDOR', 'CO_LOADER')),
    CONSTRAINT ck_cost_line_leg CHECK (leg IN ('FIRST_MILE', 'LINEHAUL', 'LAST_MILE', 'RTO', 'REVERSE_PICKUP')),
    CONSTRAINT ck_cost_line_status CHECK (status IN ('PRICED', 'UNPRICED', 'REVERSED')),
    CONSTRAINT ck_cost_line_source CHECK (source_type IN ('MANIFEST_DISPATCH', 'DELIVERY', 'PICKUP')),
    CONSTRAINT ck_cost_line_unit CHECK (unit_type IN ('MANIFEST', 'SHIPMENT')),
    CONSTRAINT ck_cost_line_priced CHECK (status <> 'PRICED' OR (partner_id IS NOT NULL AND card_id IS NOT NULL AND taxable IS NOT NULL))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'What we owe a partner for one unit of work on one leg, frozen when priced';

CREATE TABLE cost_line_boxes (
    id           BINARY(16)    NOT NULL,
    company_id   BINARY(16)    NOT NULL,
    cost_line_id BINARY(16)    NOT NULL,
    box_id       BINARY(16)    NOT NULL,
    shipment_id  BINARY(16)    NOT NULL,
    leg          VARCHAR(15)   NOT NULL,
    segment_id   BINARY(16)    NOT NULL,
    attempt      INT           NOT NULL DEFAULT 1,
    billed_kg    DECIMAL(10,3) NULL,
    amount       DECIMAL(12,2) NULL COMMENT 'This box''s share of the line (taxable), split by billed kg',
    live         INT           NULL COMMENT '1 while the line counts; NULL once reversed',

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_cost_box_once (company_id, leg, box_id, segment_id, attempt, live),
    KEY idx_cost_box_line (cost_line_id),
    KEY idx_cost_box_shipment (company_id, shipment_id),
    CONSTRAINT fk_cost_box_line FOREIGN KEY (cost_line_id) REFERENCES cost_lines (id) ON DELETE RESTRICT,
    CONSTRAINT fk_cost_box_box FOREIGN KEY (box_id) REFERENCES shipment_boxes (id) ON DELETE RESTRICT,
    CONSTRAINT ck_cost_box_live CHECK (live IS NULL OR live = 1)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'The boxes a cost line pays for, each billed once per leg and segment';
