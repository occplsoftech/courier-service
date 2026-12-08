-- =============================================================================
-- V229 — Which business customers each branch may see (owner, 2026-12-07)
--
-- The company admin picks a branch and ticks its business customers. A branch user (any user placed in or managing
-- a branch, other than the company admin) then sees only the business customers assigned to that branch; a business
-- customer assigned to no branch is seen by the company admin only. A customer may be assigned to several branches.
-- Individual customers are not affected.
--
-- Seeded from each business customer's home branch, so every branch keeps the customers it already serves.
-- =============================================================================

CREATE TABLE branch_business_customers (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NOT NULL,

    branch_id   BINARY(16) NOT NULL,
    customer_id BINARY(16) NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_branch_business_customers (company_id, branch_id, customer_id),
    KEY idx_branch_business_customers_customer (company_id, customer_id),
    CONSTRAINT fk_branch_business_customers_branch FOREIGN KEY (branch_id) REFERENCES branches (id) ON DELETE CASCADE,
    CONSTRAINT fk_branch_business_customers_customer FOREIGN KEY (customer_id) REFERENCES customers (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Business customers a branch may see; unassigned ones are company-admin only';

INSERT INTO branch_business_customers (id, company_id, branch_id, customer_id, created_at, updated_at)
SELECT UUID_TO_BIN(UUID()), c.company_id, c.home_branch_id, c.id, NOW(6), NOW(6)
FROM customers c
JOIN branches b ON b.id = c.home_branch_id AND b.company_id = c.company_id
WHERE c.customer_type = 'BUSINESS'
  AND c.home_branch_id IS NOT NULL
  AND c.deleted = FALSE;
