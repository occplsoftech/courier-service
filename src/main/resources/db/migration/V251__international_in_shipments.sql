-- =============================================================================
-- V251 — International bookings live in shipments (owner, 2026-12-12).
--
-- V249 kept international bookings in their own table (intl_shipments), so tracking, out-scan, manifests, DRS and POD
-- never saw them. From now on an international booking is a shipment like any other: shipments.booked_via =
-- 'INTERNATIONAL', the airway number is both its shipment number and its tracking number, box rows are shipment_items
-- and the charges are shipment_charges. Only what a domestic shipment has no column for is added here:
--   shipments: direction, bill type, pay-by, the courier (copied from the courier master), reference number, the
--     destination country, the consignee's company / e-mail / zip code, the consigner's state and KYC.
--   shipment_charges: the international charge split (destination, ESS, transport, clearance, other, fuel %, CGST /
--     SGST / IGST). other_charges holds destination + ESS + transport + clearance + other, gst_amount the three taxes,
--     net_amount the grand total, so every report that adds up shipment_charges counts them right.
-- Existing intl_shipments rows (and their box rows) are copied over with the same id, then the old tables are dropped.
-- The international courier master (intl_couriers) stays.
-- =============================================================================

ALTER TABLE shipments
    ADD COLUMN intl_direction           VARCHAR(10)  NULL COMMENT 'EXPORT / IMPORT; set only when booked_via = INTERNATIONAL',
    ADD COLUMN intl_bill_type           VARCHAR(10)  NULL COMMENT 'CASH / CREDIT',
    ADD COLUMN intl_pay_by              VARCHAR(20)  NULL COMMENT 'CASH / UPI / CARD / BANK_TRANSFER / CREDIT',
    ADD COLUMN intl_courier_id          BINARY(16)   NULL COMMENT 'intl_couriers.id',
    ADD COLUMN intl_courier_name        VARCHAR(100) NULL COMMENT 'copied from the courier master at booking',
    ADD COLUMN intl_forwarder           VARCHAR(100) NULL COMMENT 'copied from the courier master at booking',
    ADD COLUMN intl_ref_no              VARCHAR(60)  NULL,
    ADD COLUMN destination_country_code VARCHAR(3)   NULL,
    ADD COLUMN destination_country_name VARCHAR(100) NULL,
    ADD COLUMN receiver_company         VARCHAR(150) NULL,
    ADD COLUMN receiver_email           VARCHAR(150) NULL,
    ADD COLUMN receiver_zipcode         VARCHAR(20)  NULL,
    ADD COLUMN sender_state             VARCHAR(100) NULL,
    ADD COLUMN kyc_type                 VARCHAR(20)  NULL COMMENT 'GSTIN / AADHAAR / PAN / PASSPORT / IEC',
    ADD COLUMN kyc_number               VARCHAR(40)  NULL,
    ADD KEY idx_shipments_booked_via_date (company_id, booked_via, booking_date);

ALTER TABLE shipment_charges
    ADD COLUMN intl_destination_charge DECIMAL(12,2) NULL,
    ADD COLUMN intl_ess_charge         DECIMAL(12,2) NULL,
    ADD COLUMN intl_transport_charge   DECIMAL(12,2) NULL,
    ADD COLUMN intl_clearance_charge   DECIMAL(12,2) NULL,
    ADD COLUMN intl_other_charge       DECIMAL(12,2) NULL,
    ADD COLUMN intl_fuel_percent       DECIMAL(5,2)  NULL,
    ADD COLUMN intl_cgst_amount        DECIMAL(12,2) NULL,
    ADD COLUMN intl_sgst_amount        DECIMAL(12,2) NULL,
    ADD COLUMN intl_igst_amount        DECIMAL(12,2) NULL;

-- ---------------------------------------------------------------- copy the old bookings

-- The payment mode and service type a domestic shipment needs: a cash bill takes the company's first collect-at-booking
-- mode, a credit bill its first credit-account mode; the service type is the company's first active one (non-express
-- first, as a portal booking picks it). Any mode / type of the company is the fallback, so no row is left behind.
INSERT INTO shipments (
    id, company_id, shipment_number, tracking_number, booking_date, booking_branch_id, current_location_id,
    from_city, to_city, pickup_pincode, delivery_pincode, business_customer_id,
    sender_name, sender_address, sender_contact, receiver_name, receiver_address, receiver_contact,
    service_type_id, payment_mode_id, shipment_type, actual_weight, volumetric_weight, chargeable_weight,
    declared_value, number_of_packages, status, remarks, forwarder_number, delivery_type, flow_type, booked_via,
    intl_direction, intl_bill_type, intl_pay_by, intl_courier_id, intl_courier_name, intl_forwarder, intl_ref_no,
    destination_country_code, destination_country_name, receiver_company, receiver_email, receiver_zipcode,
    sender_state, kyc_type, kyc_number,
    created_at, created_by, updated_at, updated_by, deleted, deleted_at, deleted_by, version)
SELECT i.id, i.company_id,
       IF(EXISTS (SELECT 1 FROM shipments x WHERE x.company_id = i.company_id
                   AND (x.shipment_number = i.awb_no OR x.tracking_number = i.awb_no)),
          LEFT(CONCAT('INT', i.awb_no), 30), LEFT(i.awb_no, 30)),
       IF(EXISTS (SELECT 1 FROM shipments x WHERE x.company_id = i.company_id
                   AND (x.shipment_number = i.awb_no OR x.tracking_number = i.awb_no)),
          LEFT(CONCAT('INT', i.awb_no), 30), LEFT(i.awb_no, 30)),
       i.booking_date, i.branch_id, i.branch_id,
       i.consigner_city, LEFT(CONCAT_WS(', ', i.consignee_city, i.country_name), 120),
       COALESCE(i.consigner_pincode, '000000'), LEFT(COALESCE(i.consignee_zipcode, i.country_code), 10), i.customer_id,
       i.consigner_name, i.consigner_address, i.consigner_contact,
       i.consignee_name, i.consignee_address, LEFT(COALESCE(i.consignee_contact, i.consigner_contact), 20),
       COALESCE(
           (SELECT t.id FROM master_service_types t WHERE t.company_id = i.company_id AND t.status = 'ACTIVE' AND t.deleted = FALSE
             ORDER BY t.is_express, t.priority LIMIT 1),
           (SELECT t.id FROM master_service_types t WHERE t.company_id = i.company_id ORDER BY t.deleted, t.created_at LIMIT 1)),
       COALESCE(
           (SELECT m.id FROM master_payment_modes m WHERE m.company_id = i.company_id AND m.status = 'ACTIVE' AND m.deleted = FALSE
               AND IF(i.bill_type = 'CREDIT', m.requires_credit_account = TRUE,
                      m.collect_at_booking = TRUE AND m.collect_at_delivery = FALSE AND m.is_cash_on_delivery = FALSE
                          AND m.requires_credit_account = FALSE)
             ORDER BY m.code LIMIT 1),
           (SELECT m.id FROM master_payment_modes m WHERE m.company_id = i.company_id ORDER BY m.deleted, m.created_at LIMIT 1)),
       i.product, i.actual_weight, 0, i.chargeable_weight,
       GREATEST(i.grand_total, 1), GREATEST(i.total_boxes, 1),
       IF(i.status = 'CANCELLED', 'CANCELLED', 'BOOKED'), i.description, i.forward_no, 'DOOR', 'STANDARD', 'INTERNATIONAL',
       i.direction, i.bill_type, i.pay_by, i.courier_id, i.courier_name, i.forwarder, i.ref_no,
       i.country_code, i.country_name, i.consignee_company, i.consignee_email, i.consignee_zipcode,
       i.consigner_state, i.kyc_type, i.kyc_number,
       i.created_at, i.created_by, i.updated_at, i.updated_by, i.deleted, i.deleted_at, i.deleted_by, i.version
FROM intl_shipments i;

INSERT INTO shipment_charges (
    id, company_id, shipment_id, freight, fuel_charge, handling_charge, oda_charge, insurance_charge, gst_amount,
    discount_amount, round_off, other_charges, net_amount,
    intl_destination_charge, intl_ess_charge, intl_transport_charge, intl_clearance_charge, intl_other_charge,
    intl_fuel_percent, intl_cgst_amount, intl_sgst_amount, intl_igst_amount,
    created_at, created_by, updated_at, updated_by, deleted, version)
SELECT UUID_TO_BIN(UUID()), i.company_id, i.id, i.freight_charge, i.fuel_amount, 0, 0, 0,
       i.cgst_amount + i.sgst_amount + i.igst_amount, 0, 0,
       i.destination_charge + i.ess_charge + i.transport_charge + i.clearance_charge + i.other_charge, i.grand_total,
       i.destination_charge, i.ess_charge, i.transport_charge, i.clearance_charge, i.other_charge,
       i.fuel_percent, i.cgst_amount, i.sgst_amount, i.igst_amount,
       i.created_at, i.created_by, i.updated_at, i.updated_by, FALSE, 0
FROM intl_shipments i;

INSERT INTO shipment_items (
    id, company_id, shipment_id, item_name, quantity, weight, length_cm, width_cm, height_cm, declared_value,
    fragile, dangerous_goods, created_at, created_by, updated_at, updated_by, deleted, version)
SELECT p.id, p.company_id, p.intl_shipment_id, LEFT(COALESCE(i.description, CONCAT('Box row ', p.line_no)), 150),
       p.boxes, p.actual_weight, p.length_cm, p.width_cm, p.height_cm, NULL, FALSE, FALSE,
       p.created_at, p.created_by, p.updated_at, p.updated_by, p.deleted, 0
FROM intl_shipment_packages p
JOIN intl_shipments i ON i.id = p.intl_shipment_id;

INSERT INTO shipment_status_history (id, company_id, shipment_id, branch_id, status, previous_status, remarks,
                                     changed_by, changed_at, manual_override,
                                     created_at, created_by, updated_at, updated_by, deleted, version)
SELECT UUID_TO_BIN(UUID()), i.company_id, i.id, i.branch_id, 'BOOKED', NULL,
       CONCAT('International ', LOWER(i.direction), ' booked with ', i.courier_name),
       i.created_by, i.created_at, FALSE, i.created_at, i.created_by, i.created_at, i.created_by, FALSE, 0
FROM intl_shipments i;

INSERT INTO shipment_status_history (id, company_id, shipment_id, branch_id, status, previous_status, remarks,
                                     changed_by, changed_at, manual_override,
                                     created_at, created_by, updated_at, updated_by, deleted, version)
SELECT UUID_TO_BIN(UUID()), i.company_id, i.id, NULL, 'CANCELLED', 'BOOKED', COALESCE(i.cancel_reason, 'Cancelled'),
       i.cancelled_by, COALESCE(i.cancelled_at, i.updated_at), FALSE,
       COALESCE(i.cancelled_at, i.updated_at), i.cancelled_by, COALESCE(i.cancelled_at, i.updated_at), i.cancelled_by, FALSE, 0
FROM intl_shipments i
WHERE i.status = 'CANCELLED';

DROP TABLE intl_shipment_packages;
DROP TABLE intl_shipments;
