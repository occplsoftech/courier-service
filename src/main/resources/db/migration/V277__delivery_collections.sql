-- =============================================================================
-- V276 — What a delivery person collects at the door for a To-Pay / COD shipment.
--
-- delivery_collections: one row per shipment, written when the delivery person chooses how the customer pays:
--   CASH   - the money is in the delivery person's hand (cash in hand, handed over to the branch manager).
--   ONLINE - a single-use Razorpay UPI QR for the amount; the row turns PAID when Razorpay reports the payment
--            (webhook qr_code.credited, or the app's status check). The money lands in the company's Razorpay
--            account, not in the delivery person's cash.
-- previous_qr_ids: QRs replaced by a new one (comma-separated); a customer may still pay one of them in the
--   seconds before it is replaced, and that payment must settle the row.
-- =============================================================================
CREATE TABLE IF NOT EXISTS delivery_collections (
    id                 BINARY(16)    NOT NULL,
    company_id         BINARY(16)    NOT NULL,
    shipment_id        BINARY(16)    NOT NULL,
    shipment_number    VARCHAR(40)   NOT NULL,
    branch_id          BINARY(16)    NOT NULL COMMENT 'The delivery branch',
    delivery_user_id   BINARY(16)    NULL,
    method             VARCHAR(20)   NOT NULL COMMENT 'CASH or ONLINE',
    status             VARCHAR(20)   NOT NULL COMMENT 'PENDING or PAID',
    amount             DECIMAL(19,4) NOT NULL,
    gateway_qr_id      VARCHAR(64)   NULL,
    previous_qr_ids    VARCHAR(500)  NULL COMMENT 'Replaced QR ids, comma-separated',
    qr_image_url       VARCHAR(500)  NULL,
    qr_close_by        DATETIME(6)   NULL,
    gateway_payment_id VARCHAR(64)   NULL,
    paid_amount        DECIMAL(19,4) NULL,
    paid_at            DATETIME(6)   NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_delivery_collections_shipment (shipment_id),
    KEY idx_delivery_collections_status (company_id, status, created_at),
    KEY idx_delivery_collections_qr (gateway_qr_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'How the customer paid a To-Pay / COD shipment at delivery';
