-- =============================================================================
-- V263 — Branches a co-loader, vendor or delivery boy works for (owner, 2026-12-14)
--
-- The company admin ticks branches on a co-loader, a vendor (a Pickup & Delivery Partner branch) or a delivery boy.
-- The outscan / DRS / manifest pickers at a branch then list only the members assigned to it. A member with no rows
-- here is listed at every branch, as before. A delivery boy is also listed at his own home branch (users.branch_id).
-- Only the pickers use this; who may log in, mark duty or self-DRS where is unchanged.
-- =============================================================================

CREATE TABLE branch_assignments (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NOT NULL,

    member_type VARCHAR(20) NOT NULL COMMENT 'CO_LOADER, VENDOR or DELIVERY_BOY',
    member_id   BINARY(16)  NOT NULL COMMENT 'co_loaders.id, branches.id (PDP) or users.id',
    branch_id   BINARY(16)  NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_branch_assignments (company_id, member_type, member_id, branch_id),
    KEY idx_branch_assignments_branch (company_id, branch_id),
    CONSTRAINT fk_branch_assignments_branch FOREIGN KEY (branch_id) REFERENCES branches (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Branches a co-loader, vendor or delivery boy is listed at; none = every branch';
