-- =============================================================================
-- V232 — Shipment numbers by month: YYMM0001
--
-- A booking with no Shipment No typed is numbered <YYMM><4-digit serial> (26120001,
-- 27010001), replacing <BRANCH_CODE>-<6 digits>. The serial starts again every month
-- (India time). One counter for every company: public tracking looks a number up across
-- companies and refuses one that two of them share.
--
-- released_monthly_shipment_numbers: serials given back by a cancelled booking, reused by
-- the same company within the same month (as V100 did per branch).
-- branch_shipment_sequences and released_shipment_numbers are no longer used; kept as history.
-- =============================================================================

CREATE TABLE monthly_shipment_sequences (
    period         CHAR(4) NOT NULL COMMENT 'YYMM',
    sequence_value BIGINT  NOT NULL DEFAULT 0,
    PRIMARY KEY (period)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Counter behind auto-generated shipment numbers, one row per month';

CREATE TABLE released_monthly_shipment_numbers (
    company_id BINARY(16) NOT NULL,
    period     CHAR(4)    NOT NULL COMMENT 'YYMM',
    serial     BIGINT     NOT NULL,
    PRIMARY KEY (company_id, period, serial)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Shipment serials freed by cancellation';

-- Looked up without a company by each booking (is the number free?) and by public tracking.
CREATE INDEX idx_shipments_number ON shipments (shipment_number);
