-- =============================================================================
-- V301 - Partner carrier for a delivery PIN code our network does not serve
--
-- carrier_quotes: one connected courier's price shown on the booking screen for an unserved PIN code. The booking names the
-- quote it took, so the customer is charged what the clerk was shown; courier_cost is what the courier charges us.
-- shipments.carrier_*: the courier a shipment was booked for. It is handed over later from the hub (forward_*, V136).
-- =============================================================================

CREATE TABLE carrier_quotes (
    id               BINARY(16)     NOT NULL,
    company_id       BINARY(16)     NOT NULL,
    branch_id        BINARY(16)     NOT NULL,
    delivery_pincode VARCHAR(10)    NOT NULL,
    area_id          BINARY(16)     NULL,
    city             VARCHAR(150)   NULL,
    customer_id      BINARY(16)     NULL,
    -- what was priced: the booking must be for the same parcels
    weight_kg        DECIMAL(12, 3) NOT NULL,
    volume_cm3       DECIMAL(16, 2) NOT NULL,
    pieces           INT            NOT NULL,
    cod_amount       DECIMAL(19, 4) NULL COMMENT 'What the courier collects from the receiver; null when nothing',

    provider_code    VARCHAR(40)    NOT NULL,
    provider_name    VARCHAR(80)    NOT NULL,
    service_code     VARCHAR(80)    NOT NULL,
    service_name     VARCHAR(150)   NOT NULL,
    transport_mode   VARCHAR(20)    NULL,
    eta_max_days     INT            NULL,
    courier_cost     DECIMAL(19, 4) NOT NULL COMMENT 'The courier''s price to us, its tax included',
    freight          DECIMAL(19, 4) NOT NULL COMMENT 'Freight charged to the customer, before GST',
    expires_at       TIMESTAMP(6)   NOT NULL,
    booked           BOOLEAN        NOT NULL DEFAULT FALSE,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_carrier_quote_old (company_id, booked, expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Courier prices shown at booking for a PIN code we do not serve';

ALTER TABLE shipments
    ADD COLUMN carrier_quote_id     BINARY(16)   NULL COMMENT 'V301: booked for a partner carrier at this quote',
    ADD COLUMN carrier_provider     VARCHAR(40)  NULL,
    ADD COLUMN carrier_service_code VARCHAR(80)  NULL,
    ADD COLUMN carrier_service_name VARCHAR(150) NULL;
