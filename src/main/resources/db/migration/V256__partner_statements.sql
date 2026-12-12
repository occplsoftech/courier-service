-- =============================================================================
-- V256 — Partner statements and payments (vendor billing phase 4; docs/superpowers/specs/2026-12-11-vendor-billing-design.md).
-- One statement per partner and month, built only from frozen priced cost lines and approved notes: nobody types an
-- amount on a statement. It takes every unbilled priced line with an event date on or before the period end (a line
-- priced late rolls into the next statement) and every approved note not yet billed.
--
--   taxable       = cost lines + notes (credit +, debit −)
--   GST           = per (type, rate) group; FORWARD GST is paid to the partner, RCM GST is ours (shown, never paid)
--   invoice value = taxable + forward GST
--   TDS           = on taxable, by the partner's TDS settings (thresholds, exemption, no-PAN rate), whole rupees
--   net           = invoice value − TDS − collections (phase 5) + brought forward (a receivable carried in)
--
-- A disputed line leaves the statement and is resolved on its own: our amount stands (it bills next month), a note
-- for the difference, or the line is withdrawn. A statement is never edited after approval; corrections are notes.
-- =============================================================================
CREATE TABLE partner_statements (
    id               BINARY(16)    NOT NULL,
    company_id       BINARY(16)    NOT NULL,
    statement_no     VARCHAR(30)   NOT NULL,
    partner_id       BINARY(16)    NOT NULL,
    period           VARCHAR(7)    NOT NULL COMMENT 'YYYY-MM',
    period_from      DATE          NOT NULL,
    period_to        DATE          NOT NULL,
    status           VARCHAR(20)   NOT NULL COMMENT 'DRAFT SENT ACCEPTED INVOICE_RECEIVED MATCHED PENDING_APPROVAL APPROVED PAID SETTLED CARRIED',

    line_count       INT           NOT NULL DEFAULT 0,
    lines_taxable    DECIMAL(12,2) NOT NULL DEFAULT 0,
    notes_taxable    DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT 'Credit notes add, debit notes subtract',
    taxable          DECIMAL(12,2) NOT NULL DEFAULT 0,
    forward_gst      DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT 'GST charged by the partner: part of the invoice value',
    rcm_gst          DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT 'GST we pay under reverse charge: shown, never paid to the partner',
    gst_json         TEXT          NULL COMMENT 'GST by (type, rate): [{type, rate, taxable, gst}]',
    invoice_value    DECIMAL(12,2) NOT NULL DEFAULT 0,
    tds_section      VARCHAR(20)   NULL,
    tds_rate         DECIMAL(5,2)  NOT NULL DEFAULT 0,
    tds_base         DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT 'Amount TDS was worked on (includes catch-up once a threshold is crossed)',
    tds_amount       DECIMAL(12,2) NOT NULL DEFAULT 0,
    tds_working      VARCHAR(500)  NULL,
    collections      DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT 'Money the partner collected for us (phase 5)',
    brought_forward  DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT 'Negative: a receivable carried in from an earlier statement',
    brought_from_id  BINARY(16)    NULL,
    net              DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT 'Negative = receivable from the partner',

    sent_at          TIMESTAMP(6)  NULL,
    accepted_at      TIMESTAMP(6)  NULL,
    accepted_by      BINARY(16)    NULL,
    approved_at      TIMESTAMP(6)  NULL,
    due_date         DATE          NULL COMMENT 'Approval day + the partner''s credit days',
    closed_at        TIMESTAMP(6)  NULL,
    remarks          VARCHAR(500)  NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_statement_partner_period (company_id, partner_id, period),
    UNIQUE KEY uk_statement_no (company_id, statement_no),
    KEY idx_statement_status (company_id, status, period),
    CONSTRAINT fk_statement_partner FOREIGN KEY (partner_id) REFERENCES billing_partners (id) ON DELETE RESTRICT,
    CONSTRAINT fk_statement_brought_from FOREIGN KEY (brought_from_id) REFERENCES partner_statements (id) ON DELETE RESTRICT,
    CONSTRAINT ck_statement_status CHECK (status IN ('DRAFT', 'SENT', 'ACCEPTED', 'INVOICE_RECEIVED', 'MATCHED',
        'PENDING_APPROVAL', 'APPROVED', 'PAID', 'SETTLED', 'CARRIED')),
    CONSTRAINT ck_statement_period CHECK (period_from <= period_to)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'A partner''s monthly bill, built only from priced cost lines and approved notes';

ALTER TABLE cost_lines
    ADD CONSTRAINT fk_cost_line_statement FOREIGN KEY (statement_id) REFERENCES partner_statements (id) ON DELETE RESTRICT,
    ADD KEY idx_cost_line_statement (company_id, statement_id);

-- Credit note: we owe the partner more. Debit note: we owe less (recovery, penalty, a lost parcel).
CREATE TABLE adjustment_notes (
    id               BINARY(16)    NOT NULL,
    company_id       BINARY(16)    NOT NULL,
    note_no          VARCHAR(30)   NOT NULL,
    partner_id       BINARY(16)    NOT NULL,
    partner_role     VARCHAR(10)   NOT NULL COMMENT 'Picks the GST type and rate',
    note_type        VARCHAR(10)   NOT NULL COMMENT 'CREDIT (pay more) or DEBIT (pay less)',
    amount           DECIMAL(12,2) NOT NULL COMMENT 'Taxable, always positive; the type gives the sign',
    gst_type         VARCHAR(10)   NOT NULL,
    gst_rate         DECIMAL(5,2)  NOT NULL DEFAULT 0,
    reason           VARCHAR(500)  NOT NULL,
    cost_line_id     BINARY(16)    NULL COMMENT 'The cost line it corrects, if any',
    dispute_id       BINARY(16)    NULL COMMENT 'The dispute it settles, if any',
    status           VARCHAR(20)   NOT NULL COMMENT 'PENDING_APPROVAL, APPROVED, REJECTED',
    approved_at      TIMESTAMP(6)  NULL,
    statement_id     BINARY(16)    NULL COMMENT 'The statement that billed it',

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_note_no (company_id, note_no),
    KEY idx_note_partner (company_id, partner_id, status),
    KEY idx_note_statement (company_id, statement_id),
    CONSTRAINT fk_note_partner FOREIGN KEY (partner_id) REFERENCES billing_partners (id) ON DELETE RESTRICT,
    CONSTRAINT fk_note_line FOREIGN KEY (cost_line_id) REFERENCES cost_lines (id) ON DELETE RESTRICT,
    CONSTRAINT fk_note_statement FOREIGN KEY (statement_id) REFERENCES partner_statements (id) ON DELETE RESTRICT,
    CONSTRAINT ck_note_type CHECK (note_type IN ('CREDIT', 'DEBIT')),
    CONSTRAINT ck_note_role CHECK (partner_role IN ('VENDOR', 'CO_LOADER')),
    CONSTRAINT ck_note_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_note_amount CHECK (amount > 0),
    CONSTRAINT ck_note_billed CHECK (statement_id IS NULL OR status = 'APPROVED')
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Credit and debit notes: every correction to a partner''s pay, approved before it is billed';

-- A line the partner disputes leaves its statement until resolved.
CREATE TABLE line_disputes (
    id               BINARY(16)    NOT NULL,
    company_id       BINARY(16)    NOT NULL,
    cost_line_id     BINARY(16)    NOT NULL,
    partner_id       BINARY(16)    NOT NULL,
    statement_id     BINARY(16)    NULL COMMENT 'The statement it was taken out of (NULL if that draft was withdrawn)',
    reason           VARCHAR(500)  NOT NULL,
    partner_amount   DECIMAL(12,2) NULL COMMENT 'What the partner says is due, if they said',
    status           VARCHAR(10)   NOT NULL COMMENT 'OPEN or RESOLVED',
    outcome          VARCHAR(20)   NULL COMMENT 'OURS_STANDS, NOTE or WITHDRAWN',
    resolution       VARCHAR(500)  NULL,
    note_id          BINARY(16)    NULL,
    open_line_id     BINARY(16)    NULL COMMENT 'The line while OPEN, NULL after: one open dispute per line',
    resolved_at      TIMESTAMP(6)  NULL,
    resolved_by      BINARY(16)    NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_dispute_open (company_id, open_line_id),
    KEY idx_dispute_partner (company_id, partner_id, status),
    KEY idx_dispute_line (cost_line_id),
    CONSTRAINT fk_dispute_line FOREIGN KEY (cost_line_id) REFERENCES cost_lines (id) ON DELETE RESTRICT,
    CONSTRAINT fk_dispute_partner FOREIGN KEY (partner_id) REFERENCES billing_partners (id) ON DELETE RESTRICT,
    CONSTRAINT fk_dispute_note FOREIGN KEY (note_id) REFERENCES adjustment_notes (id) ON DELETE RESTRICT,
    CONSTRAINT ck_dispute_status CHECK (status IN ('OPEN', 'RESOLVED')),
    CONSTRAINT ck_dispute_outcome CHECK (outcome IS NULL OR outcome IN ('OURS_STANDS', 'NOTE', 'WITHDRAWN')),
    CONSTRAINT ck_dispute_open CHECK ((status = 'OPEN') = (open_line_id IS NOT NULL))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'A partner''s dispute of one cost line';

ALTER TABLE adjustment_notes
    ADD CONSTRAINT fk_note_dispute FOREIGN KEY (dispute_id) REFERENCES line_disputes (id) ON DELETE RESTRICT;

-- The partner's GST invoice for a statement, matched against it (±1 rupee for paise rounding).
CREATE TABLE partner_invoices (
    id               BINARY(16)    NOT NULL,
    company_id       BINARY(16)    NOT NULL,
    statement_id     BINARY(16)    NOT NULL,
    invoice_no       VARCHAR(40)   NOT NULL,
    invoice_date     DATE          NOT NULL,
    gstin            VARCHAR(15)   NULL,
    taxable          DECIMAL(12,2) NOT NULL,
    gst              DECIMAL(12,2) NOT NULL DEFAULT 0,
    matched          BOOLEAN       NOT NULL,
    mismatch         VARCHAR(1000) NULL COMMENT 'Why it does not match, one reason per line',

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_invoice_statement (company_id, statement_id),
    CONSTRAINT fk_invoice_statement FOREIGN KEY (statement_id) REFERENCES partner_statements (id) ON DELETE RESTRICT
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'The partner''s GST invoice for a statement';

-- Money paid to a partner for a statement, or received from one for a receivable.
CREATE TABLE partner_payments (
    id               BINARY(16)    NOT NULL,
    company_id       BINARY(16)    NOT NULL,
    statement_id     BINARY(16)    NOT NULL,
    partner_id       BINARY(16)    NOT NULL,
    direction        VARCHAR(10)   NOT NULL COMMENT 'PAID (to the partner) or RECEIVED (from the partner)',
    amount           DECIMAL(12,2) NOT NULL,
    paid_on          DATE          NOT NULL,
    mode             VARCHAR(10)   NOT NULL COMMENT 'NEFT RTGS IMPS UPI CHEQUE CASH',
    reference        VARCHAR(40)   NULL COMMENT 'UTR, UPI or cheque number',
    bank_id          BINARY(16)    NULL COMMENT 'The partner account paid into',
    remarks          VARCHAR(300)  NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_payment_statement (company_id, statement_id),
    KEY idx_payment_partner (company_id, partner_id, paid_on),
    CONSTRAINT fk_payment_statement FOREIGN KEY (statement_id) REFERENCES partner_statements (id) ON DELETE RESTRICT,
    CONSTRAINT fk_payment_partner FOREIGN KEY (partner_id) REFERENCES billing_partners (id) ON DELETE RESTRICT,
    CONSTRAINT fk_payment_bank FOREIGN KEY (bank_id) REFERENCES billing_partner_banks (id) ON DELETE RESTRICT,
    CONSTRAINT ck_payment_direction CHECK (direction IN ('PAID', 'RECEIVED')),
    CONSTRAINT ck_payment_mode CHECK (mode IN ('NEFT', 'RTGS', 'IMPS', 'UPI', 'CHEQUE', 'CASH')),
    CONSTRAINT ck_payment_amount CHECK (amount > 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Payment of a statement to a partner, or receipt of a receivable from one';
