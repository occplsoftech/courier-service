-- =============================================================================
-- V289 — A delivery user who works for a vendor or co-loader
--
-- An outside partner can keep a user login (delivery app, picked on the DRS like any delivery person) while its work is
-- costed as the partner's. One row per user: the co-loader or the Pickup-Delivery Partner branch the user works for, and
-- the first day whose deliveries count. Changing the user back to staff deletes the row; lines already written stay.
-- =============================================================================

CREATE TABLE partner_delivery_users (
    id               BINARY(16) NOT NULL,
    company_id       BINARY(16) NOT NULL,
    user_id          BINARY(16) NOT NULL,
    co_loader_id     BINARY(16) NULL,
    vendor_branch_id BINARY(16) NULL,
    from_date        DATE       NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_partner_delivery_users_user (company_id, user_id),
    CONSTRAINT ck_partner_delivery_users_one CHECK ((co_loader_id IS NULL) <> (vendor_branch_id IS NULL))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Delivery users who work for a vendor or co-loader';
