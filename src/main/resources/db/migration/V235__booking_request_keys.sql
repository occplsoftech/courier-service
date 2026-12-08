-- =============================================================================
-- V235: a booking sent twice is booked once
--
-- booking_request: the Idempotency-Key the app sends with a booking, and the shipment it made. On a weak signal the
-- reply can get lost after the shipment was saved; sending the booking again with the same key returns that shipment.
-- Written in the booking's own transaction, so a booking that failed leaves no row and can be corrected and resent.
-- =============================================================================

CREATE TABLE booking_request (
    id              BINARY(16)   NOT NULL,
    company_id      BINARY(16)   NOT NULL,
    user_id         BINARY(16)   NOT NULL,
    idempotency_key VARCHAR(80)  NOT NULL,
    -- SHA-256 of the booking as sent: the same key with other details is refused.
    request_hash    VARCHAR(64)  NOT NULL,
    shipment_id     BINARY(16)   NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_booking_request_key (company_id, user_id, idempotency_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Request keys of bookings, so a repeated request does not book twice';
