-- =============================================================================
-- V264 — Partner application: three department approvals
--
-- An application ("lead") becomes APPROVED only once Operation, Tech / IT and
-- Admin, Accounts & Legal have each approved it. A user decides the step that
-- matches their department; a company admin can decide any step. Any one step
-- rejecting it moves the application to REJECTED. Reopening a rejected or on-hold
-- application clears its decisions so the three steps start again.
-- =============================================================================

CREATE TABLE partner_application_approvals (
    id             BINARY(16) NOT NULL,
    company_id     BINARY(16) NOT NULL,
    application_id BINARY(16) NOT NULL,

    -- OPERATION | TECH | ADMIN_LEGAL
    step        VARCHAR(20)   NOT NULL,
    -- APPROVED | REJECTED
    decision    VARCHAR(20)   NOT NULL,
    remarks     VARCHAR(1000) NULL,
    decided_by  BINARY(16)    NOT NULL,
    decided_at  DATETIME(6)   NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_partner_app_approval_step (company_id, application_id, step)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Join with us: department approvals (Operation, Tech / IT, Admin & Legal)';
