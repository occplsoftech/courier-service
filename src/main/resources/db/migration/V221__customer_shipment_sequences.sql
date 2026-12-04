-- =============================================================================
-- V221 — Shipment numbers from the customer's own series (bulk booking)
--
-- A business customer's bulk-booked OCCPL Network shipment (no Shipment No given on the
-- sheet) is numbered <CUSTOMER_CODE>-<6-digit serial>, e.g. VIWA-000001, counting per
-- customer. One row per customer; handed out through the same LAST_INSERT_ID upsert as
-- branch_shipment_sequences, so concurrent bookings get distinct values.
-- =============================================================================

CREATE TABLE customer_shipment_sequences (
    customer_id    BINARY(16) NOT NULL,
    sequence_value BIGINT     NOT NULL DEFAULT 0,
    PRIMARY KEY (customer_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Counter behind a business customer''s own shipment-number series (bulk booking)';
