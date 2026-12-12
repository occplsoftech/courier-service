-- =============================================================================
-- V252 — Maker-checker approvals: a configurable chain of 1 to 3 steps per company and subject type
-- (vendor billing: bank accounts now; rate cards, notes and statements later). The maker never decides,
-- and one person decides at most one step of a request.
-- =============================================================================
CREATE TABLE approval_policies (
    id                        BINARY(16)   NOT NULL,
    company_id                BINARY(16)   NOT NULL,
    subject_type              VARCHAR(30)  NOT NULL,
    step_roles                VARCHAR(200) NOT NULL COMMENT 'Comma-separated role codes, one per step, in order',
    admin_may_decide_any_step BOOLEAN      NOT NULL DEFAULT TRUE,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_approval_policy_subject (company_id, subject_type)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Who approves what: the ordered approval steps per subject type (absent = one step, company admin)';

CREATE TABLE approval_requests (
    id                        BINARY(16)   NOT NULL,
    company_id                BINARY(16)   NOT NULL,
    subject_type              VARCHAR(30)  NOT NULL,
    subject_id                BINARY(16)   NOT NULL,
    summary                   VARCHAR(300) NOT NULL,
    maker_id                  BINARY(16)   NULL,
    status                    VARCHAR(10)  NOT NULL DEFAULT 'PENDING',
    current_step              INT          NOT NULL DEFAULT 1,
    step_roles                VARCHAR(200) NOT NULL COMMENT 'The policy''s steps when raised (a later policy change does not move it)',
    admin_may_decide_any_step BOOLEAN      NOT NULL DEFAULT TRUE,
    closed_at                 TIMESTAMP(6) NULL,
    pending_key               VARCHAR(80)  NULL COMMENT 'subject while PENDING, NULL after: at most one open request per subject',

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_approval_request_pending (company_id, pending_key),
    KEY idx_approval_request_status (company_id, status, created_at),
    KEY idx_approval_request_subject (company_id, subject_type, subject_id),
    CONSTRAINT ck_approval_request_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'One thing waiting for (or past) approval';

CREATE TABLE approval_decisions (
    id          BINARY(16)   NOT NULL,
    company_id  BINARY(16)   NOT NULL,
    request_id  BINARY(16)   NOT NULL,
    step_no     INT          NOT NULL,
    decider_id  BINARY(16)   NOT NULL,
    decision    VARCHAR(10)  NOT NULL,
    comment     VARCHAR(500) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_approval_decision_step (request_id, step_no),
    UNIQUE KEY uk_approval_decision_person (request_id, decider_id),
    CONSTRAINT fk_approval_decision_request FOREIGN KEY (request_id) REFERENCES approval_requests (id) ON DELETE RESTRICT,
    CONSTRAINT ck_approval_decision CHECK (decision IN ('APPROVE', 'REJECT'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Each step''s decision; one per step and one per person per request';
