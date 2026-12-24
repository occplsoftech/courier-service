-- =============================================================================
-- V294 — One cash bill for several shipments of a customer
--
-- The shipments a cash bill (V288) covers, each with the details and amount it was billed with. A shipment is on one live
-- bill at most: `live` is TRUE while the bill is issued and NULL once it is cancelled, and MySQL allows any number of NULLs
-- in a unique key. cash_bills.shipment_id / shipment_number keep the bill's first shipment.
-- =============================================================================

CREATE TABLE cash_bill_shipments (
    id                 BINARY(16)     NOT NULL,
    company_id         BINARY(16)     NOT NULL,
    bill_id            BINARY(16)     NOT NULL,
    line_no            INT            NOT NULL,
    shipment_id        BINARY(16)     NOT NULL,
    live               BOOLEAN        NULL,

    shipment_number    VARCHAR(50)    NOT NULL,
    booking_date       DATE           NOT NULL,
    from_city          VARCHAR(120)   NULL,
    to_city            VARCHAR(120)   NULL,
    receiver_name      VARCHAR(150)   NOT NULL,
    number_of_packages INT            NOT NULL,
    chargeable_weight  DECIMAL(12, 3) NOT NULL,
    -- What the shipment was charged without GST; the lines add up to the bill's taxable_amount + non_taxable_amount
    amount             DECIMAL(14, 2) NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_cash_bill_shipments_live (company_id, shipment_id, live),
    UNIQUE KEY uk_cash_bill_shipments_line (bill_id, line_no),
    CONSTRAINT fk_cash_bill_shipments_bill FOREIGN KEY (bill_id) REFERENCES cash_bills (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'The shipments of a cash bill, as billed';

-- Bills issued before this version have one shipment each; the bill's own id is reused for its line.
INSERT INTO cash_bill_shipments (id, company_id, bill_id, line_no, shipment_id, live, shipment_number, booking_date, from_city,
                                 to_city, receiver_name, number_of_packages, chargeable_weight, amount, created_at, created_by,
                                 updated_at, updated_by)
SELECT b.id, b.company_id, b.id, 1, b.shipment_id, CASE WHEN b.status = 'ISSUED' AND b.deleted = 0 THEN TRUE END,
       b.shipment_number, COALESCE(s.booking_date, b.bill_date), s.from_city, s.to_city, COALESCE(s.receiver_name, ''),
       COALESCE(s.number_of_packages, 1), COALESCE(s.chargeable_weight, 0), b.taxable_amount + b.non_taxable_amount, b.created_at, b.created_by,
       b.updated_at, b.updated_by
FROM cash_bills b LEFT JOIN shipments s ON s.id = b.shipment_id;
