-- =============================================================================
-- V248 — International shipment booking (owner, 2026-12-10, from the old software's international form).
--
-- intl_couriers: the courier master: courier name, its forwarder and its fuel surcharge %. A booking copies the
--   courier's name, forwarder and fuel % at booking time, so a later change does not move old bookings.
-- intl_shipments: one export / import booking. The courier's airway (AWB) number is the shipment number and is
--   unique in the company. Charges and GST are typed by hand; the server adds them up again:
--   total = freight + destination + ess + transport + clearance + other; fuel = total x fuel % / 100;
--   sub total = total + fuel; grand total = sub total + cgst + sgst + igst.
-- intl_shipment_packages: box rows: boxes x weight per box = actual weight; L x W x H (cm) optional.
-- A cash booking adds its grand total to the booking user's petty cash (cash in hand), as a domestic cash booking.
-- =============================================================================

CREATE TABLE intl_couriers (
    id                     BINARY(16)   NOT NULL,
    company_id             BINARY(16)   NOT NULL,
    name                   VARCHAR(100) NOT NULL,
    forwarder              VARCHAR(100) NULL,
    fuel_surcharge_percent DECIMAL(5,2) NOT NULL DEFAULT 0.00,
    active                 BOOLEAN      NOT NULL DEFAULT TRUE,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_intl_couriers_company (company_id, name),
    CONSTRAINT ck_intl_courier_fuel CHECK (fuel_surcharge_percent >= 0 AND fuel_surcharge_percent <= 100)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'International courier master: forwarder and fuel surcharge %';

CREATE TABLE intl_shipments (
    id                BINARY(16)   NOT NULL,
    company_id        BINARY(16)   NOT NULL,
    branch_id         BINARY(16)   NOT NULL,
    booking_date      DATE         NOT NULL,
    direction         VARCHAR(10)  NOT NULL COMMENT 'EXPORT / IMPORT',
    bill_type         VARCHAR(10)  NOT NULL COMMENT 'CASH / CREDIT',
    product           VARCHAR(20)  NOT NULL COMMENT 'DOCUMENT / NON_DOCUMENT',
    courier_id        BINARY(16)   NOT NULL,
    courier_name      VARCHAR(100) NOT NULL,
    forwarder         VARCHAR(100) NULL,
    awb_no            VARCHAR(40)  NOT NULL COMMENT 'courier airway number = shipment number',
    awb_key           VARCHAR(40)  GENERATED ALWAYS AS (IF(deleted, NULL, awb_no)) STORED,
    forward_no        VARCHAR(60)  NULL,
    description       VARCHAR(500) NULL,

    customer_id       BINARY(16)   NULL,
    consigner_name    VARCHAR(150) NOT NULL,
    consigner_contact VARCHAR(20)  NOT NULL,
    consigner_address VARCHAR(500) NOT NULL,
    consigner_pincode VARCHAR(10)  NULL,
    consigner_state   VARCHAR(100) NULL,
    consigner_city    VARCHAR(100) NULL,
    kyc_type          VARCHAR(20)  NULL COMMENT 'GSTIN / AADHAAR / PAN / PASSPORT / IEC',
    kyc_number        VARCHAR(40)  NULL,

    consignee_name    VARCHAR(150) NOT NULL,
    consignee_company VARCHAR(150) NULL,
    consignee_address VARCHAR(500) NOT NULL,
    consignee_city    VARCHAR(100) NULL,
    consignee_zipcode VARCHAR(20)  NULL,
    country_code      VARCHAR(3)   NOT NULL,
    country_name      VARCHAR(100) NOT NULL,
    consignee_contact VARCHAR(25)  NULL,
    consignee_email   VARCHAR(150) NULL,

    total_boxes       INT           NOT NULL,
    actual_weight     DECIMAL(10,3) NOT NULL,
    chargeable_weight DECIMAL(10,3) NOT NULL,

    freight_charge     DECIMAL(12,2) NOT NULL DEFAULT 0,
    destination_charge DECIMAL(12,2) NOT NULL DEFAULT 0,
    ess_charge         DECIMAL(12,2) NOT NULL DEFAULT 0,
    transport_charge   DECIMAL(12,2) NOT NULL DEFAULT 0,
    clearance_charge   DECIMAL(12,2) NOT NULL DEFAULT 0,
    other_charge       DECIMAL(12,2) NOT NULL DEFAULT 0,
    total_charge       DECIMAL(12,2) NOT NULL,
    fuel_percent       DECIMAL(5,2)  NOT NULL DEFAULT 0,
    fuel_amount        DECIMAL(12,2) NOT NULL DEFAULT 0,
    sub_total          DECIMAL(12,2) NOT NULL,
    cgst_amount        DECIMAL(12,2) NOT NULL DEFAULT 0,
    sgst_amount        DECIMAL(12,2) NOT NULL DEFAULT 0,
    igst_amount        DECIMAL(12,2) NOT NULL DEFAULT 0,
    grand_total        DECIMAL(12,2) NOT NULL,
    pay_by             VARCHAR(20)   NOT NULL COMMENT 'CASH / UPI / CARD / BANK_TRANSFER / CREDIT',
    ref_no             VARCHAR(60)   NULL,

    status             VARCHAR(12)   NOT NULL DEFAULT 'BOOKED' COMMENT 'BOOKED / CANCELLED',
    cancelled_at       TIMESTAMP(6)  NULL,
    cancelled_by       BINARY(16)    NULL,
    cancel_reason      VARCHAR(255)  NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_intl_shipments_awb (company_id, awb_key),
    KEY idx_intl_shipments_branch_date (company_id, branch_id, booking_date),
    KEY idx_intl_shipments_date (company_id, booking_date),
    CONSTRAINT ck_intl_direction CHECK (direction IN ('EXPORT', 'IMPORT')),
    CONSTRAINT ck_intl_bill_type CHECK (bill_type IN ('CASH', 'CREDIT')),
    CONSTRAINT ck_intl_product CHECK (product IN ('DOCUMENT', 'NON_DOCUMENT')),
    CONSTRAINT ck_intl_pay_by CHECK (pay_by IN ('CASH', 'UPI', 'CARD', 'BANK_TRANSFER', 'CREDIT')),
    CONSTRAINT ck_intl_status CHECK (status IN ('BOOKED', 'CANCELLED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'International export / import bookings; AWB = shipment number';

CREATE TABLE intl_shipment_packages (
    id                BINARY(16)    NOT NULL,
    company_id        BINARY(16)    NOT NULL,
    intl_shipment_id  BINARY(16)    NOT NULL,
    line_no           INT           NOT NULL,
    boxes             INT           NOT NULL,
    weight_per_box    DECIMAL(10,3) NOT NULL,
    actual_weight     DECIMAL(10,3) NOT NULL,
    length_cm         DECIMAL(8,2)  NULL,
    width_cm          DECIMAL(8,2)  NULL,
    height_cm         DECIMAL(8,2)  NULL,
    chargeable_weight DECIMAL(10,3) NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_intl_packages_shipment (intl_shipment_id, line_no),
    CONSTRAINT fk_intl_packages_shipment FOREIGN KEY (intl_shipment_id) REFERENCES intl_shipments (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Box rows of an international booking';

-- Menu tree (as courier-web navigation.config.ts): OCCPL Operation > International Booking / International Shipments,
-- Masters > International Couriers.
SET @now = UTC_TIMESTAMP(6);
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'intl-booking', 'International Booking', 'flight_takeoff', '/shipments/international/new', 'SHIPMENT', 10, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'occpl-operation' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'intl-booking' OR (x.deleted = FALSE AND x.route = '/shipments/international/new'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'intl-shipments', 'International Shipments', 'travel_explore', '/shipments/international', 'SHIPMENT', 11, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'occpl-operation' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'intl-shipments' OR (x.deleted = FALSE AND x.route = '/shipments/international'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'intl-couriers', 'International Couriers', 'flight', '/masters/international-couriers', 'MASTER_DATA', 20, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'intl-couriers' OR (x.deleted = FALSE AND x.route = '/masters/international-couriers'));
