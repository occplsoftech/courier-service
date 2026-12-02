-- =============================================================================
-- V215 — Partner API (owner, 2026-12-02: GrandSpeed books through our API and gets status updates back)
--
-- A business customer's own system books shipments and gets the AWB at once, reads its rates and serviceable pincodes,
-- and receives a status update (webhook) on every change, with the POD when delivered. Payment is credit (TBB) at the
-- customer's own rates; every API booking is booked at the one branch set for the customer (Shaniwarpeth Pune hub).
--
--   partner_api_settings       one per customer: the booking branch, the AWB series (prefix + next number), the webhook
--   partner_api_keys           access key (public, sent on every call) + secret (encrypted; signs every call, never sent)
--   partner_serviceable_areas  the pincodes / cities the customer may book to (none = nothing is serviceable)
--   partner_orders             the customer's order number → the shipment it booked (idempotent booking)
--   partner_webhook_events     the outbox: one row per status change to send, written in the status change's transaction
-- =============================================================================

CREATE TABLE partner_api_settings (
    id          BINARY(16)   NOT NULL,
    company_id  BINARY(16)   NOT NULL,
    customer_id BINARY(16)   NOT NULL,

    enabled            BOOLEAN      NOT NULL DEFAULT TRUE,
    -- Every API booking is booked here (the pickup hub).
    booking_branch_id  BINARY(16)   NOT NULL,
    -- AWB = awb_prefix + '-' + 6-digit serial (GS0001-000001). The prefix defaults to the customer code.
    awb_prefix         VARCHAR(20)  NOT NULL,
    awb_next           BIGINT       NOT NULL DEFAULT 1,

    -- Status updates: POSTed here, signed with the secret (HMAC-SHA256). Null url = no updates sent.
    webhook_url               VARCHAR(500)  NULL,
    webhook_secret_encrypted  VARCHAR(1000) NULL,
    webhook_enabled           BOOLEAN       NOT NULL DEFAULT FALSE,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN      NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT       NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_partner_settings_customer (company_id, customer_id),
    UNIQUE KEY uk_partner_settings_prefix (company_id, awb_prefix),
    CONSTRAINT fk_partner_settings_branch FOREIGN KEY (booking_branch_id) REFERENCES branches (id),
    CONSTRAINT ck_partner_settings_awb_next CHECK (awb_next >= 1)
);

CREATE TABLE partner_api_keys (
    id          BINARY(16)   NOT NULL,
    company_id  BINARY(16)   NOT NULL,
    customer_id BINARY(16)   NOT NULL,

    name              VARCHAR(100)  NOT NULL,
    -- Public part, sent on every call (X-Access-Key). Unique across all companies: it alone finds the key.
    access_key        VARCHAR(40)   NOT NULL,
    -- Signs every call (HMAC-SHA256); shown once when created, then only kept encrypted.
    secret_encrypted  VARCHAR(1000) NOT NULL,
    -- ACTIVE | REVOKED
    status            VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    last_used_at      TIMESTAMP(6)  NULL,
    revoked_at        TIMESTAMP(6)  NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN      NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT       NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_partner_keys_access_key (access_key),
    KEY idx_partner_keys_customer (company_id, customer_id),
    CONSTRAINT ck_partner_keys_status CHECK (status IN ('ACTIVE', 'REVOKED'))
);

CREATE TABLE partner_serviceable_areas (
    id          BINARY(16)   NOT NULL,
    company_id  BINARY(16)   NOT NULL,
    customer_id BINARY(16)   NOT NULL,

    -- PINCODE (pincode set) | CITY (city_id set: every pincode of the city)
    kind        VARCHAR(10)  NOT NULL,
    pincode     VARCHAR(6)   NULL,
    city_id     BINARY(16)   NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN      NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT       NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_partner_areas_customer (company_id, customer_id, kind),
    CONSTRAINT ck_partner_areas_kind CHECK (
        (kind = 'PINCODE' AND pincode IS NOT NULL AND city_id IS NULL)
        OR (kind = 'CITY' AND city_id IS NOT NULL AND pincode IS NULL))
);

CREATE TABLE partner_orders (
    id           BINARY(16)   NOT NULL,
    company_id   BINARY(16)   NOT NULL,
    customer_id  BINARY(16)   NOT NULL,

    order_number VARCHAR(60)  NOT NULL,
    shipment_id  BINARY(16)   NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN      NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT       NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_partner_orders_number (company_id, customer_id, order_number),
    UNIQUE KEY uk_partner_orders_shipment (shipment_id)
);

CREATE TABLE partner_webhook_events (
    id          BINARY(16)   NOT NULL,
    company_id  BINARY(16)   NOT NULL,
    customer_id BINARY(16)   NOT NULL,
    shipment_id BINARY(16)   NOT NULL,

    -- Public event code: BOOKED, MANIFESTED, IN_TRANSIT, REACHED_HUB, OUT_FOR_DELIVERY, DELIVERY_FAILED, DELIVERED,
    -- RTO_INITIATED, RTO_DELIVERED, CANCELLED, POD_UPLOADED, …
    event_type  VARCHAR(40)  NOT NULL,
    occurred_at TIMESTAMP(6) NOT NULL,
    -- Per shipment, rising: a receiver drops an update older than the last it applied.
    sequence    BIGINT       NOT NULL,
    remarks     VARCHAR(500) NULL,
    branch_id   BINARY(16)   NULL,

    -- PENDING → SENT | FAILED (gave up after the last retry; Resend puts it back to PENDING)
    state            VARCHAR(10)   NOT NULL DEFAULT 'PENDING',
    attempts         INT           NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMP(6)  NOT NULL,
    last_attempt_at  TIMESTAMP(6)  NULL,
    last_http_status INT           NULL,
    last_error       VARCHAR(500)  NULL,
    sent_at          TIMESTAMP(6)  NULL,
    -- The body as last sent (kept for the delivery log).
    payload          JSON          NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN      NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT       NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_partner_events_due (state, next_attempt_at),
    KEY idx_partner_events_customer (company_id, customer_id, created_at),
    KEY idx_partner_events_shipment (shipment_id, sequence),
    CONSTRAINT ck_partner_events_state CHECK (state IN ('PENDING', 'SENT', 'FAILED'))
);
