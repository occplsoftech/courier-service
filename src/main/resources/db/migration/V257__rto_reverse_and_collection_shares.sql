-- =============================================================================
-- V257 — Vendor billing phase 5 (docs/superpowers/specs/2026-12-11-vendor-billing-design.md, "Phase 5").
-- RTO lines: written when a return to the sender starts, PROVISIONAL until the parcel is scanned in back at its
-- booking branch, then PRICED (billable in that month). Portal return pickups are priced on the REVERSE_PICKUP leg.
-- Collection shares: a vendor's agreed share of the to-pay and COD amounts on a shipment it delivered, added to its
-- earnings on the statement that bills the delivery line. The collected money itself is settled through the branch
-- wallet as today, so the statement shows it but deducts nothing.
-- =============================================================================

ALTER TABLE cost_lines
    DROP CHECK ck_cost_line_status,
    DROP CHECK ck_cost_line_source;
ALTER TABLE cost_lines
    MODIFY status VARCHAR(12) NOT NULL,
    ADD CONSTRAINT ck_cost_line_status CHECK (status IN ('PRICED', 'PROVISIONAL', 'UNPRICED', 'REVERSED')),
    ADD CONSTRAINT ck_cost_line_source CHECK (source_type IN ('MANIFEST_DISPATCH', 'DELIVERY', 'PICKUP', 'RTO')),
    ADD CONSTRAINT ck_cost_line_provisional CHECK (status <> 'PROVISIONAL' OR (leg = 'RTO' AND card_id IS NOT NULL AND taxable IS NOT NULL));

CREATE TABLE partner_collections (
    id             BINARY(16)    NOT NULL,
    company_id     BINARY(16)    NOT NULL,
    partner_id     BINARY(16)    NOT NULL,
    cost_line_id   BINARY(16)    NOT NULL COMMENT 'The delivery (last-mile) line; billed with it',
    shipment_id    BINARY(16)    NOT NULL,
    shipment_ref   VARCHAR(60)   NOT NULL,
    component      VARCHAR(20)   NOT NULL,
    amount         DECIMAL(12,2) NOT NULL COMMENT 'Collected from the consignee (before GST)',
    share_pct      DECIMAL(5,2)  NOT NULL COMMENT 'The vendor''s share on its card',
    share_amount   DECIMAL(12,2) NOT NULL COMMENT 'Added to the vendor''s earnings',
    gst_type       VARCHAR(10)   NOT NULL,
    gst_rate       DECIMAL(5,2)  NOT NULL DEFAULT 0,
    event_date     DATE          NOT NULL,
    status         VARCHAR(10)   NOT NULL DEFAULT 'ACTIVE',

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_collection_line_component (company_id, cost_line_id, component),
    KEY idx_collection_partner (company_id, partner_id, event_date),
    KEY idx_collection_shipment (company_id, shipment_id),
    CONSTRAINT fk_collection_partner FOREIGN KEY (partner_id) REFERENCES billing_partners (id) ON DELETE RESTRICT,
    CONSTRAINT fk_collection_line FOREIGN KEY (cost_line_id) REFERENCES cost_lines (id) ON DELETE RESTRICT,
    CONSTRAINT ck_collection_component CHECK (component IN ('TOPAY_FREIGHT', 'TOPAY_CHARGE', 'DOCKET', 'COD', 'COD_FEE')),
    CONSTRAINT ck_collection_amount CHECK (amount > 0 AND share_amount >= 0 AND share_amount <= amount),
    CONSTRAINT ck_collection_pct CHECK (share_pct >= 0 AND share_pct <= 100),
    CONSTRAINT ck_collection_status CHECK (status IN ('ACTIVE', 'REVERSED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

ALTER TABLE partner_statements
    ADD COLUMN shares_taxable DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT 'Vendor shares of to-pay and COD amounts' AFTER notes_taxable,
    ADD COLUMN collected      DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT 'To-pay and COD collected on its deliveries: shown, settled by the branch wallet' AFTER collections;
