-- =============================================================================
-- V197 — Clear the test data before production (owner, 2026-11-29)
--
-- This server becomes production. The owner asked to delete, for good, every customer, shipment and branch made while
-- testing, with everything that hangs off them, and the customers' own charges; then the real branches, customers and
-- shipments come in with the import screens.
--
-- Deleted (all rows): shipments and everything about them (items, charges, history, documents, payments, e-way bills,
-- manifests, delivery runs and OTPs, PODs, crossings, hub scans, pickups, portal bookings / orders / quotes, invoices,
-- follow-ups, unserviceable requests, cash handovers, communication log, notifications, support tickets); customers with
-- addresses, API keys, courier access, old customer pricing, Charges Master settings; branches with courier access,
-- pincode mapping, district level freight, pickup-delivery partner rates / earnings / statements, vehicles, bus depots
-- and routes, routes and Rate Master rows; wallet transactions, recharges and top-ups.
-- Deleted (some rows): customers' Charges Master overrides, markup rules and zone-tariff rate cards (with slabs and
-- charges); branch and customer wallets; branch / customer address distances and KYC; the logins of branches, hubs and
-- customers (portal users) — except super admins, platform admins and company admins, who are kept (their branch / hub
-- link is cleared).
-- Kept: companies, company settings, masters (geography, pincodes, zones, regions, service / package / payment types),
-- the company zone tariff (Pune cash rate card), Charges Master company values, co-loaders, plans, roles, permissions,
-- audit and activity logs, and the number counters (AWB, DRS, tickets: never reused).
--
-- Backup: every row deleted is first copied to backup_20261129_<table> (same columns).
-- Safety: every foreign key of the schema is counted for loose references before and after the deletes; if the deletes
-- leave anything pointing at a deleted row, the migration fails and the copies and deletes are rolled back together
-- (only the empty backup tables stay).
-- =============================================================================

-- ---- backup tables (empty copies of the structure, without foreign keys) ---------------------------------------------
CREATE TABLE IF NOT EXISTS backup_20261129_shipments LIKE shipments;
CREATE TABLE IF NOT EXISTS backup_20261129_shipment_items LIKE shipment_items;
CREATE TABLE IF NOT EXISTS backup_20261129_shipment_charges LIKE shipment_charges;
CREATE TABLE IF NOT EXISTS backup_20261129_shipment_status_history LIKE shipment_status_history;
CREATE TABLE IF NOT EXISTS backup_20261129_shipment_documents LIKE shipment_documents;
CREATE TABLE IF NOT EXISTS backup_20261129_shipment_assets LIKE shipment_assets;
CREATE TABLE IF NOT EXISTS backup_20261129_shipment_booking_charges LIKE shipment_booking_charges;
CREATE TABLE IF NOT EXISTS backup_20261129_shipment_payments LIKE shipment_payments;
CREATE TABLE IF NOT EXISTS backup_20261129_shipment_sla_breaches LIKE shipment_sla_breaches;
CREATE TABLE IF NOT EXISTS backup_20261129_shipment_exceptions LIKE shipment_exceptions;
CREATE TABLE IF NOT EXISTS backup_20261129_shipment_bus_crossings LIKE shipment_bus_crossings;
CREATE TABLE IF NOT EXISTS backup_20261129_shipment_bus_crossing_stops LIKE shipment_bus_crossing_stops;
CREATE TABLE IF NOT EXISTS backup_20261129_eway_bill LIKE eway_bill;
CREATE TABLE IF NOT EXISTS backup_20261129_delivery_assignment LIKE delivery_assignment;
CREATE TABLE IF NOT EXISTS backup_20261129_delivery_dispatch_otp LIKE delivery_dispatch_otp;
CREATE TABLE IF NOT EXISTS backup_20261129_pod_verification LIKE pod_verification;
CREATE TABLE IF NOT EXISTS backup_20261129_crossing_details LIKE crossing_details;
CREATE TABLE IF NOT EXISTS backup_20261129_hub_out_scans LIKE hub_out_scans;
CREATE TABLE IF NOT EXISTS backup_20261129_manifests LIKE manifests;
CREATE TABLE IF NOT EXISTS backup_20261129_released_shipment_numbers LIKE released_shipment_numbers;
CREATE TABLE IF NOT EXISTS backup_20261129_branch_shipment_sequences LIKE branch_shipment_sequences;
CREATE TABLE IF NOT EXISTS backup_20261129_pickup_requests LIKE pickup_requests;
CREATE TABLE IF NOT EXISTS backup_20261129_portal_bookings LIKE portal_bookings;
CREATE TABLE IF NOT EXISTS backup_20261129_portal_booking_photos LIKE portal_booking_photos;
CREATE TABLE IF NOT EXISTS backup_20261129_portal_booking_photo_files LIKE portal_booking_photo_files;
CREATE TABLE IF NOT EXISTS backup_20261129_portal_orders LIKE portal_orders;
CREATE TABLE IF NOT EXISTS backup_20261129_rate_quotes LIKE rate_quotes;
CREATE TABLE IF NOT EXISTS backup_20261129_rate_quote_options LIKE rate_quote_options;
CREATE TABLE IF NOT EXISTS backup_20261129_shop_connections LIKE shop_connections;
CREATE TABLE IF NOT EXISTS backup_20261129_customer_invoices LIKE customer_invoices;
CREATE TABLE IF NOT EXISTS backup_20261129_customer_invoice_lines LIKE customer_invoice_lines;
CREATE TABLE IF NOT EXISTS backup_20261129_customer_invoice_payments LIKE customer_invoice_payments;
CREATE TABLE IF NOT EXISTS backup_20261129_booking_summary_email_log LIKE booking_summary_email_log;
CREATE TABLE IF NOT EXISTS backup_20261129_follow_up LIKE follow_up;
CREATE TABLE IF NOT EXISTS backup_20261129_follow_up_history LIKE follow_up_history;
CREATE TABLE IF NOT EXISTS backup_20261129_unserviceable_requests LIKE unserviceable_requests;
CREATE TABLE IF NOT EXISTS backup_20261129_cash_handovers LIKE cash_handovers;
CREATE TABLE IF NOT EXISTS backup_20261129_communication_log LIKE communication_log;
CREATE TABLE IF NOT EXISTS backup_20261129_notifications LIKE notifications;
CREATE TABLE IF NOT EXISTS backup_20261129_daily_report_log LIKE daily_report_log;
CREATE TABLE IF NOT EXISTS backup_20261129_tickets LIKE tickets;
CREATE TABLE IF NOT EXISTS backup_20261129_ticket_messages LIKE ticket_messages;
CREATE TABLE IF NOT EXISTS backup_20261129_ticket_attachments LIKE ticket_attachments;
CREATE TABLE IF NOT EXISTS backup_20261129_ticket_status_history LIKE ticket_status_history;
CREATE TABLE IF NOT EXISTS backup_20261129_ticket_assignment_history LIKE ticket_assignment_history;
CREATE TABLE IF NOT EXISTS backup_20261129_customers LIKE customers;
CREATE TABLE IF NOT EXISTS backup_20261129_customer_addresses LIKE customer_addresses;
CREATE TABLE IF NOT EXISTS backup_20261129_customer_api_keys LIKE customer_api_keys;
CREATE TABLE IF NOT EXISTS backup_20261129_customer_courier_access LIKE customer_courier_access;
CREATE TABLE IF NOT EXISTS backup_20261129_customer_pricing_zones LIKE customer_pricing_zones;
CREATE TABLE IF NOT EXISTS backup_20261129_customer_zone_locations LIKE customer_zone_locations;
CREATE TABLE IF NOT EXISTS backup_20261129_customer_zone_rates LIKE customer_zone_rates;
CREATE TABLE IF NOT EXISTS backup_20261129_customer_zone_rate_slabs LIKE customer_zone_rate_slabs;
CREATE TABLE IF NOT EXISTS backup_20261129_customer_structure_rates LIKE customer_structure_rates;
CREATE TABLE IF NOT EXISTS backup_20261129_customer_booking_settings LIKE customer_booking_settings;
CREATE TABLE IF NOT EXISTS backup_20261129_branches LIKE branches;
CREATE TABLE IF NOT EXISTS backup_20261129_branch_courier_access LIKE branch_courier_access;
CREATE TABLE IF NOT EXISTS backup_20261129_branch_pincode_mapping LIKE branch_pincode_mapping;
CREATE TABLE IF NOT EXISTS backup_20261129_district_level_freight LIKE district_level_freight;
CREATE TABLE IF NOT EXISTS backup_20261129_pdp_billing_settings LIKE pdp_billing_settings;
CREATE TABLE IF NOT EXISTS backup_20261129_pdp_earnings LIKE pdp_earnings;
CREATE TABLE IF NOT EXISTS backup_20261129_pdp_rate_cards LIKE pdp_rate_cards;
CREATE TABLE IF NOT EXISTS backup_20261129_pdp_rate_slabs LIKE pdp_rate_slabs;
CREATE TABLE IF NOT EXISTS backup_20261129_pdp_statements LIKE pdp_statements;
CREATE TABLE IF NOT EXISTS backup_20261129_vehicles LIKE vehicles;
CREATE TABLE IF NOT EXISTS backup_20261129_bus_depots LIKE bus_depots;
CREATE TABLE IF NOT EXISTS backup_20261129_bus_crossing_routes LIKE bus_crossing_routes;
CREATE TABLE IF NOT EXISTS backup_20261129_bus_crossing_route_stops LIKE bus_crossing_route_stops;
CREATE TABLE IF NOT EXISTS backup_20261129_master_routes LIKE master_routes;
CREATE TABLE IF NOT EXISTS backup_20261129_rate_master LIKE rate_master;
CREATE TABLE IF NOT EXISTS backup_20261129_wallet_transactions LIKE wallet_transactions;
CREATE TABLE IF NOT EXISTS backup_20261129_wallet_recharge_orders LIKE wallet_recharge_orders;
CREATE TABLE IF NOT EXISTS backup_20261129_wallet_topup_requests LIKE wallet_topup_requests;
CREATE TABLE IF NOT EXISTS backup_20261129_booking_charge_rates LIKE booking_charge_rates;
CREATE TABLE IF NOT EXISTS backup_20261129_pricing_markup_rules LIKE pricing_markup_rules;
CREATE TABLE IF NOT EXISTS backup_20261129_tariff_rate_cards LIKE tariff_rate_cards;
CREATE TABLE IF NOT EXISTS backup_20261129_tariff_rate_slabs LIKE tariff_rate_slabs;
CREATE TABLE IF NOT EXISTS backup_20261129_tariff_charge_rules LIKE tariff_charge_rules;
CREATE TABLE IF NOT EXISTS backup_20261129_wallets LIKE wallets;
CREATE TABLE IF NOT EXISTS backup_20261129_address_distance LIKE address_distance;
CREATE TABLE IF NOT EXISTS backup_20261129_kyc_profiles LIKE kyc_profiles;
CREATE TABLE IF NOT EXISTS backup_20261129_kyc_documents LIKE kyc_documents;
CREATE TABLE IF NOT EXISTS backup_20261129_kyc_document_files LIKE kyc_document_files;
CREATE TABLE IF NOT EXISTS backup_20261129_kyc_otps LIKE kyc_otps;
CREATE TABLE IF NOT EXISTS backup_20261129_users LIKE users;
CREATE TABLE IF NOT EXISTS backup_20261129_user_roles LIKE user_roles;
CREATE TABLE IF NOT EXISTS backup_20261129_user_company_roles LIKE user_company_roles;
CREATE TABLE IF NOT EXISTS backup_20261129_user_sessions LIKE user_sessions;
CREATE TABLE IF NOT EXISTS backup_20261129_refresh_tokens LIKE refresh_tokens;
CREATE TABLE IF NOT EXISTS backup_20261129_password_reset_tokens LIKE password_reset_tokens;
CREATE TABLE IF NOT EXISTS backup_20261129_email_verification_tokens LIKE email_verification_tokens;
CREATE TABLE IF NOT EXISTS backup_20261129_user_permission_overrides LIKE user_permission_overrides;

-- The orphan check. Everything that commits (these CREATEs) comes first; from the copies below to the check, one transaction.
DROP PROCEDURE IF EXISTS v197_count_orphans;
-- Counts, for every single-column foreign key, the rows whose value points at no row. Phase 'before' records the counts;
-- phase 'after' fails when a key has more than before (the deletes left something pointing at a deleted row). Loose
-- references that were already there are not this migration's business.
CREATE PROCEDURE v197_count_orphans(IN phase VARCHAR(10))
BEGIN
    DECLARE done INT DEFAULT FALSE;
    DECLARE t, c, rt, rc VARCHAR(64);
    DECLARE was BIGINT;
    DECLARE fks CURSOR FOR
        SELECT k.table_name, k.column_name, k.referenced_table_name, k.referenced_column_name
        FROM information_schema.key_column_usage k
        WHERE k.table_schema = DATABASE() AND k.referenced_table_name IS NOT NULL
          AND k.table_name NOT LIKE 'backup%'
          AND (SELECT COUNT(*) FROM information_schema.key_column_usage x
               WHERE x.table_schema = k.table_schema AND x.constraint_name = k.constraint_name
                 AND x.table_name = k.table_name) = 1;
    DECLARE CONTINUE HANDLER FOR NOT FOUND SET done = TRUE;
    OPEN fks;
    scan: LOOP
        FETCH fks INTO t, c, rt, rc;
        IF done THEN LEAVE scan; END IF;
        SET @q = CONCAT('SELECT COUNT(*) INTO @orphans FROM `', t, '` x WHERE x.`', c, '` IS NOT NULL AND NOT EXISTS ',
                        '(SELECT 1 FROM `', rt, '` p WHERE p.`', rc, '` = x.`', c, '`)');
        PREPARE s FROM @q; EXECUTE s; DEALLOCATE PREPARE s;
        IF phase = 'before' THEN
            INSERT INTO tmp_v197_orphans (fk, n) VALUES (CONCAT(t, '.', c), @orphans);
        ELSE
            SET was = (SELECT n FROM tmp_v197_orphans WHERE fk = CONCAT(t, '.', c));
            IF @orphans > IFNULL(was, 0) THEN
                SET @msg = CONCAT('V197: ', @orphans - IFNULL(was, 0), ' row(s) of ', t, '.', c,
                                  ' would point at a deleted ', rt, ' row; nothing was deleted');
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = @msg;
            END IF;
        END IF;
    END LOOP;
    CLOSE fks;
END;

-- ---- what goes, in some tables ----------------------------------------------------------------------------------------
CREATE TEMPORARY TABLE tmp_v197_users (id BINARY(16) PRIMARY KEY);
INSERT INTO tmp_v197_users
SELECT u.id FROM users u
WHERE (u.branch_id IS NOT NULL OR u.hub_id IS NOT NULL OR u.customer_id IS NOT NULL)
  AND NOT EXISTS (SELECT 1 FROM user_roles r WHERE r.user_id = u.id AND r.role IN ('SUPER_ADMIN', 'PLATFORM_ADMIN', 'COMPANY_ADMIN'))
  AND NOT EXISTS (SELECT 1 FROM user_company_roles r WHERE r.user_id = u.id AND r.deleted = FALSE
                  AND r.role_code IN ('SUPER_ADMIN', 'PLATFORM_ADMIN', 'COMPANY_ADMIN'));

CREATE TEMPORARY TABLE tmp_v197_cards (id BINARY(16) PRIMARY KEY);
INSERT INTO tmp_v197_cards SELECT id FROM tariff_rate_cards WHERE customer_id IS NOT NULL;

CREATE TEMPORARY TABLE tmp_v197_kyc (id BINARY(16) PRIMARY KEY);
INSERT INTO tmp_v197_kyc SELECT id FROM kyc_profiles
WHERE subject_type IN ('BRANCH', 'CUSTOMER') OR (subject_type = 'USER' AND subject_id IN (SELECT id FROM tmp_v197_users));

CREATE TEMPORARY TABLE tmp_v197_kyc_docs (id BINARY(16) PRIMARY KEY);
INSERT INTO tmp_v197_kyc_docs SELECT id FROM kyc_documents WHERE profile_id IN (SELECT id FROM tmp_v197_kyc);

CREATE TEMPORARY TABLE tmp_v197_orphans (fk VARCHAR(140) PRIMARY KEY, n BIGINT NOT NULL);
CALL v197_count_orphans('before');

-- ---- backup copies --------------------------------------------------------------------------------------------------
INSERT IGNORE INTO backup_20261129_shipments SELECT * FROM shipments;
INSERT IGNORE INTO backup_20261129_shipment_items SELECT * FROM shipment_items;
INSERT IGNORE INTO backup_20261129_shipment_charges SELECT * FROM shipment_charges;
INSERT IGNORE INTO backup_20261129_shipment_status_history SELECT * FROM shipment_status_history;
INSERT IGNORE INTO backup_20261129_shipment_documents SELECT * FROM shipment_documents;
INSERT IGNORE INTO backup_20261129_shipment_assets SELECT * FROM shipment_assets;
INSERT IGNORE INTO backup_20261129_shipment_booking_charges SELECT * FROM shipment_booking_charges;
INSERT IGNORE INTO backup_20261129_shipment_payments SELECT * FROM shipment_payments;
INSERT IGNORE INTO backup_20261129_shipment_sla_breaches SELECT * FROM shipment_sla_breaches;
INSERT IGNORE INTO backup_20261129_shipment_exceptions SELECT * FROM shipment_exceptions;
INSERT IGNORE INTO backup_20261129_shipment_bus_crossings SELECT * FROM shipment_bus_crossings;
INSERT IGNORE INTO backup_20261129_shipment_bus_crossing_stops SELECT * FROM shipment_bus_crossing_stops;
INSERT IGNORE INTO backup_20261129_eway_bill SELECT * FROM eway_bill;
INSERT IGNORE INTO backup_20261129_delivery_assignment SELECT * FROM delivery_assignment;
INSERT IGNORE INTO backup_20261129_delivery_dispatch_otp SELECT * FROM delivery_dispatch_otp;
INSERT IGNORE INTO backup_20261129_pod_verification SELECT * FROM pod_verification;
INSERT IGNORE INTO backup_20261129_crossing_details SELECT * FROM crossing_details;
INSERT IGNORE INTO backup_20261129_hub_out_scans SELECT * FROM hub_out_scans;
INSERT IGNORE INTO backup_20261129_manifests SELECT * FROM manifests;
INSERT IGNORE INTO backup_20261129_released_shipment_numbers SELECT * FROM released_shipment_numbers;
INSERT IGNORE INTO backup_20261129_branch_shipment_sequences SELECT * FROM branch_shipment_sequences;
INSERT IGNORE INTO backup_20261129_pickup_requests SELECT * FROM pickup_requests;
INSERT IGNORE INTO backup_20261129_portal_bookings SELECT * FROM portal_bookings;
INSERT IGNORE INTO backup_20261129_portal_booking_photos SELECT * FROM portal_booking_photos;
INSERT IGNORE INTO backup_20261129_portal_booking_photo_files SELECT * FROM portal_booking_photo_files;
INSERT IGNORE INTO backup_20261129_portal_orders SELECT * FROM portal_orders;
INSERT IGNORE INTO backup_20261129_rate_quotes SELECT * FROM rate_quotes;
INSERT IGNORE INTO backup_20261129_rate_quote_options SELECT * FROM rate_quote_options;
INSERT IGNORE INTO backup_20261129_shop_connections SELECT * FROM shop_connections;
INSERT IGNORE INTO backup_20261129_customer_invoices SELECT * FROM customer_invoices;
INSERT IGNORE INTO backup_20261129_customer_invoice_lines SELECT * FROM customer_invoice_lines;
INSERT IGNORE INTO backup_20261129_customer_invoice_payments SELECT * FROM customer_invoice_payments;
INSERT IGNORE INTO backup_20261129_booking_summary_email_log SELECT * FROM booking_summary_email_log;
INSERT IGNORE INTO backup_20261129_follow_up SELECT * FROM follow_up;
INSERT IGNORE INTO backup_20261129_follow_up_history SELECT * FROM follow_up_history;
INSERT IGNORE INTO backup_20261129_unserviceable_requests SELECT * FROM unserviceable_requests;
INSERT IGNORE INTO backup_20261129_cash_handovers SELECT * FROM cash_handovers;
INSERT IGNORE INTO backup_20261129_communication_log SELECT * FROM communication_log;
INSERT IGNORE INTO backup_20261129_notifications SELECT * FROM notifications;
INSERT IGNORE INTO backup_20261129_daily_report_log SELECT * FROM daily_report_log;
INSERT IGNORE INTO backup_20261129_tickets SELECT * FROM tickets;
INSERT IGNORE INTO backup_20261129_ticket_messages SELECT * FROM ticket_messages;
INSERT IGNORE INTO backup_20261129_ticket_attachments SELECT * FROM ticket_attachments;
INSERT IGNORE INTO backup_20261129_ticket_status_history SELECT * FROM ticket_status_history;
INSERT IGNORE INTO backup_20261129_ticket_assignment_history SELECT * FROM ticket_assignment_history;
INSERT IGNORE INTO backup_20261129_customers SELECT * FROM customers;
INSERT IGNORE INTO backup_20261129_customer_addresses SELECT * FROM customer_addresses;
INSERT IGNORE INTO backup_20261129_customer_api_keys SELECT * FROM customer_api_keys;
INSERT IGNORE INTO backup_20261129_customer_courier_access SELECT * FROM customer_courier_access;
INSERT IGNORE INTO backup_20261129_customer_pricing_zones SELECT * FROM customer_pricing_zones;
INSERT IGNORE INTO backup_20261129_customer_zone_locations SELECT * FROM customer_zone_locations;
INSERT IGNORE INTO backup_20261129_customer_zone_rates SELECT * FROM customer_zone_rates;
INSERT IGNORE INTO backup_20261129_customer_zone_rate_slabs SELECT * FROM customer_zone_rate_slabs;
INSERT IGNORE INTO backup_20261129_customer_structure_rates SELECT * FROM customer_structure_rates;
INSERT IGNORE INTO backup_20261129_customer_booking_settings SELECT * FROM customer_booking_settings;
INSERT IGNORE INTO backup_20261129_branches SELECT * FROM branches;
INSERT IGNORE INTO backup_20261129_branch_courier_access SELECT * FROM branch_courier_access;
INSERT IGNORE INTO backup_20261129_branch_pincode_mapping SELECT * FROM branch_pincode_mapping;
INSERT IGNORE INTO backup_20261129_district_level_freight SELECT * FROM district_level_freight;
INSERT IGNORE INTO backup_20261129_pdp_billing_settings SELECT * FROM pdp_billing_settings;
INSERT IGNORE INTO backup_20261129_pdp_earnings SELECT * FROM pdp_earnings;
INSERT IGNORE INTO backup_20261129_pdp_rate_cards SELECT * FROM pdp_rate_cards;
INSERT IGNORE INTO backup_20261129_pdp_rate_slabs SELECT * FROM pdp_rate_slabs;
INSERT IGNORE INTO backup_20261129_pdp_statements SELECT * FROM pdp_statements;
INSERT IGNORE INTO backup_20261129_vehicles SELECT * FROM vehicles;
INSERT IGNORE INTO backup_20261129_bus_depots SELECT * FROM bus_depots;
INSERT IGNORE INTO backup_20261129_bus_crossing_routes SELECT * FROM bus_crossing_routes;
INSERT IGNORE INTO backup_20261129_bus_crossing_route_stops SELECT * FROM bus_crossing_route_stops;
INSERT IGNORE INTO backup_20261129_master_routes SELECT * FROM master_routes;
INSERT IGNORE INTO backup_20261129_rate_master SELECT * FROM rate_master;
INSERT IGNORE INTO backup_20261129_wallet_transactions SELECT * FROM wallet_transactions;
INSERT IGNORE INTO backup_20261129_wallet_recharge_orders SELECT * FROM wallet_recharge_orders;
INSERT IGNORE INTO backup_20261129_wallet_topup_requests SELECT * FROM wallet_topup_requests;
INSERT IGNORE INTO backup_20261129_booking_charge_rates SELECT * FROM booking_charge_rates WHERE customer_id IS NOT NULL;
INSERT IGNORE INTO backup_20261129_pricing_markup_rules SELECT * FROM pricing_markup_rules WHERE customer_id IS NOT NULL;
INSERT IGNORE INTO backup_20261129_tariff_rate_cards SELECT * FROM tariff_rate_cards WHERE customer_id IS NOT NULL;
INSERT IGNORE INTO backup_20261129_tariff_rate_slabs SELECT * FROM tariff_rate_slabs WHERE rate_card_id IN (SELECT id FROM tmp_v197_cards);
INSERT IGNORE INTO backup_20261129_tariff_charge_rules SELECT * FROM tariff_charge_rules WHERE rate_card_id IN (SELECT id FROM tmp_v197_cards);
INSERT IGNORE INTO backup_20261129_wallets SELECT * FROM wallets WHERE branch_id IS NOT NULL OR customer_id IS NOT NULL;
INSERT IGNORE INTO backup_20261129_address_distance SELECT * FROM address_distance WHERE address_type IN ('BRANCH', 'CUSTOMER');
INSERT IGNORE INTO backup_20261129_kyc_profiles SELECT * FROM kyc_profiles WHERE subject_type IN ('BRANCH', 'CUSTOMER') OR (subject_type = 'USER' AND subject_id IN (SELECT id FROM tmp_v197_users));
INSERT IGNORE INTO backup_20261129_kyc_documents SELECT * FROM kyc_documents WHERE profile_id IN (SELECT id FROM tmp_v197_kyc);
INSERT IGNORE INTO backup_20261129_kyc_document_files SELECT * FROM kyc_document_files WHERE document_id IN (SELECT id FROM tmp_v197_kyc_docs);
INSERT IGNORE INTO backup_20261129_kyc_otps SELECT * FROM kyc_otps WHERE profile_id IN (SELECT id FROM tmp_v197_kyc);
INSERT IGNORE INTO backup_20261129_users SELECT * FROM users WHERE id IN (SELECT id FROM tmp_v197_users);
INSERT IGNORE INTO backup_20261129_user_roles SELECT * FROM user_roles WHERE user_id IN (SELECT id FROM tmp_v197_users);
INSERT IGNORE INTO backup_20261129_user_company_roles SELECT * FROM user_company_roles WHERE user_id IN (SELECT id FROM tmp_v197_users);
INSERT IGNORE INTO backup_20261129_user_sessions SELECT * FROM user_sessions WHERE user_id IN (SELECT id FROM tmp_v197_users);
INSERT IGNORE INTO backup_20261129_refresh_tokens SELECT * FROM refresh_tokens WHERE user_id IN (SELECT id FROM tmp_v197_users);
INSERT IGNORE INTO backup_20261129_password_reset_tokens SELECT * FROM password_reset_tokens WHERE user_id IN (SELECT id FROM tmp_v197_users);
INSERT IGNORE INTO backup_20261129_email_verification_tokens SELECT * FROM email_verification_tokens WHERE user_id IN (SELECT id FROM tmp_v197_users);
INSERT IGNORE INTO backup_20261129_user_permission_overrides SELECT * FROM user_permission_overrides WHERE user_id IN (SELECT id FROM tmp_v197_users);

-- ---- delete -------------------------------------------------------------------------------------------------------------
SET FOREIGN_KEY_CHECKS = 0;
DELETE FROM booking_charge_rates WHERE customer_id IS NOT NULL;
DELETE FROM pricing_markup_rules WHERE customer_id IS NOT NULL;
DELETE FROM tariff_rate_cards WHERE customer_id IS NOT NULL;
DELETE FROM tariff_rate_slabs WHERE rate_card_id IN (SELECT id FROM tmp_v197_cards);
DELETE FROM tariff_charge_rules WHERE rate_card_id IN (SELECT id FROM tmp_v197_cards);
DELETE FROM wallets WHERE branch_id IS NOT NULL OR customer_id IS NOT NULL;
DELETE FROM address_distance WHERE address_type IN ('BRANCH', 'CUSTOMER');
DELETE FROM kyc_profiles WHERE subject_type IN ('BRANCH', 'CUSTOMER') OR (subject_type = 'USER' AND subject_id IN (SELECT id FROM tmp_v197_users));
DELETE FROM kyc_documents WHERE profile_id IN (SELECT id FROM tmp_v197_kyc);
DELETE FROM kyc_document_files WHERE document_id IN (SELECT id FROM tmp_v197_kyc_docs);
DELETE FROM kyc_otps WHERE profile_id IN (SELECT id FROM tmp_v197_kyc);
DELETE FROM shipments;
DELETE FROM shipment_items;
DELETE FROM shipment_charges;
DELETE FROM shipment_status_history;
DELETE FROM shipment_documents;
DELETE FROM shipment_assets;
DELETE FROM shipment_booking_charges;
DELETE FROM shipment_payments;
DELETE FROM shipment_sla_breaches;
DELETE FROM shipment_exceptions;
DELETE FROM shipment_bus_crossings;
DELETE FROM shipment_bus_crossing_stops;
DELETE FROM eway_bill;
DELETE FROM delivery_assignment;
DELETE FROM delivery_dispatch_otp;
DELETE FROM pod_verification;
DELETE FROM crossing_details;
DELETE FROM hub_out_scans;
DELETE FROM manifests;
DELETE FROM released_shipment_numbers;
DELETE FROM branch_shipment_sequences;
DELETE FROM pickup_requests;
DELETE FROM portal_bookings;
DELETE FROM portal_booking_photos;
DELETE FROM portal_booking_photo_files;
DELETE FROM portal_orders;
DELETE FROM rate_quotes;
DELETE FROM rate_quote_options;
DELETE FROM shop_connections;
DELETE FROM customer_invoices;
DELETE FROM customer_invoice_lines;
DELETE FROM customer_invoice_payments;
DELETE FROM booking_summary_email_log;
DELETE FROM follow_up;
DELETE FROM follow_up_history;
DELETE FROM unserviceable_requests;
DELETE FROM cash_handovers;
DELETE FROM communication_log;
DELETE FROM notifications;
DELETE FROM daily_report_log;
DELETE FROM tickets;
DELETE FROM ticket_messages;
DELETE FROM ticket_attachments;
DELETE FROM ticket_status_history;
DELETE FROM ticket_assignment_history;
DELETE FROM customers;
DELETE FROM customer_addresses;
DELETE FROM customer_api_keys;
DELETE FROM customer_courier_access;
DELETE FROM customer_pricing_zones;
DELETE FROM customer_zone_locations;
DELETE FROM customer_zone_rates;
DELETE FROM customer_zone_rate_slabs;
DELETE FROM customer_structure_rates;
DELETE FROM customer_booking_settings;
DELETE FROM branches;
DELETE FROM branch_courier_access;
DELETE FROM branch_pincode_mapping;
DELETE FROM district_level_freight;
DELETE FROM pdp_billing_settings;
DELETE FROM pdp_earnings;
DELETE FROM pdp_rate_cards;
DELETE FROM pdp_rate_slabs;
DELETE FROM pdp_statements;
DELETE FROM vehicles;
DELETE FROM bus_depots;
DELETE FROM bus_crossing_routes;
DELETE FROM bus_crossing_route_stops;
DELETE FROM master_routes;
DELETE FROM rate_master;
DELETE FROM wallet_transactions;
DELETE FROM wallet_recharge_orders;
DELETE FROM wallet_topup_requests;
DELETE FROM user_roles WHERE user_id IN (SELECT id FROM tmp_v197_users);
DELETE FROM user_company_roles WHERE user_id IN (SELECT id FROM tmp_v197_users);
DELETE FROM user_sessions WHERE user_id IN (SELECT id FROM tmp_v197_users);
DELETE FROM refresh_tokens WHERE user_id IN (SELECT id FROM tmp_v197_users);
DELETE FROM password_reset_tokens WHERE user_id IN (SELECT id FROM tmp_v197_users);
DELETE FROM email_verification_tokens WHERE user_id IN (SELECT id FROM tmp_v197_users);
DELETE FROM user_permission_overrides WHERE user_id IN (SELECT id FROM tmp_v197_users);
DELETE FROM users WHERE id IN (SELECT id FROM tmp_v197_users);
-- Kept admins no longer belong to a (deleted) branch or hub.
UPDATE users SET branch_id = NULL, hub_id = NULL WHERE branch_id IS NOT NULL OR hub_id IS NOT NULL;
SET FOREIGN_KEY_CHECKS = 1;

CALL v197_count_orphans('after');
DROP PROCEDURE v197_count_orphans;
DROP TEMPORARY TABLE tmp_v197_orphans;
DROP TEMPORARY TABLE tmp_v197_users;
DROP TEMPORARY TABLE tmp_v197_cards;
DROP TEMPORARY TABLE tmp_v197_kyc;
DROP TEMPORARY TABLE tmp_v197_kyc_docs;
