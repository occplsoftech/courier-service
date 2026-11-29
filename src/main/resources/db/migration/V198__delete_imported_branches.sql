-- =============================================================================
-- V198 — Delete the branches imported from the old software (owner, 2026-11-29)
--
-- The owner imported the old branch master (codes BC0001, BC0002, BC0003, BC0004, BC0005, BC0006, BC0007, BC0008, BC0012) and asked to delete those branches, to
-- import them again with the branch user's name on each login. Deleted for good: those branches, their logins (branch
-- users that are not super / platform / company admins), their wallets (with transactions, recharges, top-ups), pincode
-- mapping, courier access, sequences, KYC, address distances, vehicles, bus depots and routes, routes, Rate Master rows,
-- pickup-delivery partner rates / earnings / statements, district level freight and cash handovers.
--
-- A branch that already has work on it — any shipment, manifest, delivery run, pickup, scan, crossing, payment,
-- exception, status history or customer home branch — is KEPT, so nothing booked since the import is lost.
-- Admins attached to a deleted branch keep their login (their branch link is cleared).
--
-- Backup: every deleted row is first copied to backup_20261129b_<table>. Safety: loose references are counted on every
-- single-column foreign key before and after; more after → the migration fails and rolls back (only the empty backup
-- tables stay). If it ever fails: DELETE FROM flyway_schema_history WHERE version = '198' AND success = 0;
-- =============================================================================

-- ---- backup tables ------------------------------------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS backup_20261129b_branch_courier_access LIKE branch_courier_access;
CREATE TABLE IF NOT EXISTS backup_20261129b_branch_pincode_mapping LIKE branch_pincode_mapping;
CREATE TABLE IF NOT EXISTS backup_20261129b_branch_shipment_sequences LIKE branch_shipment_sequences;
CREATE TABLE IF NOT EXISTS backup_20261129b_released_shipment_numbers LIKE released_shipment_numbers;
CREATE TABLE IF NOT EXISTS backup_20261129b_district_level_freight LIKE district_level_freight;
CREATE TABLE IF NOT EXISTS backup_20261129b_pdp_billing_settings LIKE pdp_billing_settings;
CREATE TABLE IF NOT EXISTS backup_20261129b_pdp_earnings LIKE pdp_earnings;
CREATE TABLE IF NOT EXISTS backup_20261129b_pdp_statements LIKE pdp_statements;
CREATE TABLE IF NOT EXISTS backup_20261129b_pdp_rate_slabs LIKE pdp_rate_slabs;
CREATE TABLE IF NOT EXISTS backup_20261129b_pdp_rate_cards LIKE pdp_rate_cards;
CREATE TABLE IF NOT EXISTS backup_20261129b_vehicles LIKE vehicles;
CREATE TABLE IF NOT EXISTS backup_20261129b_bus_crossing_route_stops LIKE bus_crossing_route_stops;
CREATE TABLE IF NOT EXISTS backup_20261129b_bus_crossing_routes LIKE bus_crossing_routes;
CREATE TABLE IF NOT EXISTS backup_20261129b_bus_depots LIKE bus_depots;
CREATE TABLE IF NOT EXISTS backup_20261129b_rate_master LIKE rate_master;
CREATE TABLE IF NOT EXISTS backup_20261129b_master_routes LIKE master_routes;
CREATE TABLE IF NOT EXISTS backup_20261129b_cash_handovers LIKE cash_handovers;
CREATE TABLE IF NOT EXISTS backup_20261129b_wallet_transactions LIKE wallet_transactions;
CREATE TABLE IF NOT EXISTS backup_20261129b_wallet_recharge_orders LIKE wallet_recharge_orders;
CREATE TABLE IF NOT EXISTS backup_20261129b_wallet_topup_requests LIKE wallet_topup_requests;
CREATE TABLE IF NOT EXISTS backup_20261129b_wallets LIKE wallets;
CREATE TABLE IF NOT EXISTS backup_20261129b_address_distance LIKE address_distance;
CREATE TABLE IF NOT EXISTS backup_20261129b_kyc_document_files LIKE kyc_document_files;
CREATE TABLE IF NOT EXISTS backup_20261129b_kyc_documents LIKE kyc_documents;
CREATE TABLE IF NOT EXISTS backup_20261129b_kyc_otps LIKE kyc_otps;
CREATE TABLE IF NOT EXISTS backup_20261129b_kyc_profiles LIKE kyc_profiles;
CREATE TABLE IF NOT EXISTS backup_20261129b_notifications LIKE notifications;
CREATE TABLE IF NOT EXISTS backup_20261129b_user_roles LIKE user_roles;
CREATE TABLE IF NOT EXISTS backup_20261129b_user_company_roles LIKE user_company_roles;
CREATE TABLE IF NOT EXISTS backup_20261129b_user_sessions LIKE user_sessions;
CREATE TABLE IF NOT EXISTS backup_20261129b_refresh_tokens LIKE refresh_tokens;
CREATE TABLE IF NOT EXISTS backup_20261129b_password_reset_tokens LIKE password_reset_tokens;
CREATE TABLE IF NOT EXISTS backup_20261129b_email_verification_tokens LIKE email_verification_tokens;
CREATE TABLE IF NOT EXISTS backup_20261129b_user_permission_overrides LIKE user_permission_overrides;
CREATE TABLE IF NOT EXISTS backup_20261129b_users LIKE users;
CREATE TABLE IF NOT EXISTS backup_20261129b_branches LIKE branches;

-- Working tables (ordinary tables: MySQL cannot read a temporary table twice in one statement); dropped at the end.
DROP TABLE IF EXISTS tmp_v198_branches;
CREATE TABLE tmp_v198_branches (id BINARY(16) PRIMARY KEY) ENGINE = InnoDB;
DROP TABLE IF EXISTS tmp_v198_users;
CREATE TABLE tmp_v198_users (id BINARY(16) PRIMARY KEY) ENGINE = InnoDB;
DROP TABLE IF EXISTS tmp_v198_wallets;
CREATE TABLE tmp_v198_wallets (id BINARY(16) PRIMARY KEY) ENGINE = InnoDB;
DROP TABLE IF EXISTS tmp_v198_kyc;
CREATE TABLE tmp_v198_kyc (id BINARY(16) PRIMARY KEY) ENGINE = InnoDB;
DROP TABLE IF EXISTS tmp_v198_kyc_docs;
CREATE TABLE tmp_v198_kyc_docs (id BINARY(16) PRIMARY KEY) ENGINE = InnoDB;
DROP TABLE IF EXISTS tmp_v198_orphans;
CREATE TABLE tmp_v198_orphans (fk VARCHAR(140) PRIMARY KEY, n BIGINT NOT NULL) ENGINE = InnoDB;

DROP PROCEDURE IF EXISTS v198_count_orphans;
CREATE PROCEDURE v198_count_orphans(IN phase VARCHAR(10))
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
            INSERT INTO tmp_v198_orphans (fk, n) VALUES (CONCAT(t, '.', c), @orphans);
        ELSE
            SET was = (SELECT n FROM tmp_v198_orphans WHERE fk = CONCAT(t, '.', c));
            IF @orphans > IFNULL(was, 0) THEN
                SET @msg = CONCAT('V198: ', @orphans - IFNULL(was, 0), ' row(s) of ', t, '.', c,
                                  ' would point at a deleted ', rt, ' row; nothing was deleted');
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = @msg;
            END IF;
        END IF;
    END LOOP;
    CLOSE fks;
END;

-- ---- what goes ---------------------------------------------------------------------------------------------------------
INSERT INTO tmp_v198_branches
SELECT b.id FROM branches b
WHERE b.branch_code IN ('BC0001', 'BC0002', 'BC0003', 'BC0004', 'BC0005', 'BC0006', 'BC0007', 'BC0008', 'BC0012')
  AND NOT EXISTS (SELECT 1 FROM shipments s WHERE s.booking_branch_id = b.id OR s.delivery_branch_id = b.id)
  AND NOT EXISTS (SELECT 1 FROM manifests m WHERE m.booking_branch_id = b.id OR m.delivery_branch_id = b.id)
  AND NOT EXISTS (SELECT 1 FROM delivery_assignment d WHERE d.delivery_branch_id = b.id)
  AND NOT EXISTS (SELECT 1 FROM pickup_requests p WHERE p.booking_branch_id = b.id OR p.pdp_branch_id = b.id)
  AND NOT EXISTS (SELECT 1 FROM shipment_status_history h WHERE h.branch_id = b.id)
  AND NOT EXISTS (SELECT 1 FROM hub_out_scans h WHERE h.hub_branch_id = b.id)
  AND NOT EXISTS (SELECT 1 FROM crossing_details c WHERE c.branch_id = b.id)
  AND NOT EXISTS (SELECT 1 FROM shipment_payments p WHERE p.booking_branch_id = b.id)
  AND NOT EXISTS (SELECT 1 FROM shipment_exceptions e WHERE e.hub_branch_id = b.id)
  AND NOT EXISTS (SELECT 1 FROM customers c WHERE c.home_branch_id = b.id)
  AND NOT EXISTS (SELECT 1 FROM follow_up f WHERE f.branch_id = b.id)
  AND NOT EXISTS (SELECT 1 FROM branches h WHERE h.assigned_hub_id = b.id AND h.branch_code NOT IN ('BC0001', 'BC0002', 'BC0003', 'BC0004', 'BC0005', 'BC0006', 'BC0007', 'BC0008', 'BC0012'));

INSERT INTO tmp_v198_users
SELECT u.id FROM users u
WHERE (u.branch_id IN (SELECT id FROM tmp_v198_branches) OR u.hub_id IN (SELECT id FROM tmp_v198_branches))
  AND NOT EXISTS (SELECT 1 FROM user_roles r WHERE r.user_id = u.id AND r.role IN ('SUPER_ADMIN', 'PLATFORM_ADMIN', 'COMPANY_ADMIN'))
  AND NOT EXISTS (SELECT 1 FROM user_company_roles r WHERE r.user_id = u.id AND r.deleted = FALSE
                  AND r.role_code IN ('SUPER_ADMIN', 'PLATFORM_ADMIN', 'COMPANY_ADMIN'));

INSERT INTO tmp_v198_wallets SELECT id FROM wallets WHERE branch_id IN (SELECT id FROM tmp_v198_branches);

INSERT INTO tmp_v198_kyc SELECT id FROM kyc_profiles
WHERE (subject_type = 'BRANCH' AND subject_id IN (SELECT id FROM tmp_v198_branches))
   OR (subject_type = 'USER' AND subject_id IN (SELECT id FROM tmp_v198_users));

INSERT INTO tmp_v198_kyc_docs SELECT id FROM kyc_documents WHERE profile_id IN (SELECT id FROM tmp_v198_kyc);

CALL v198_count_orphans('before');

-- ---- backup copies --------------------------------------------------------------------------------------------------
INSERT IGNORE INTO backup_20261129b_branch_courier_access SELECT * FROM branch_courier_access WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_branch_pincode_mapping SELECT * FROM branch_pincode_mapping WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_branch_shipment_sequences SELECT * FROM branch_shipment_sequences WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_released_shipment_numbers SELECT * FROM released_shipment_numbers WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_district_level_freight SELECT * FROM district_level_freight WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_pdp_billing_settings SELECT * FROM pdp_billing_settings WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_pdp_earnings SELECT * FROM pdp_earnings WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_pdp_statements SELECT * FROM pdp_statements WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_pdp_rate_slabs SELECT * FROM pdp_rate_slabs WHERE rate_id IN (SELECT id FROM pdp_rate_cards WHERE branch_id IN (SELECT id FROM tmp_v198_branches));
INSERT IGNORE INTO backup_20261129b_pdp_rate_cards SELECT * FROM pdp_rate_cards WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_vehicles SELECT * FROM vehicles WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_bus_crossing_route_stops SELECT * FROM bus_crossing_route_stops WHERE depot_id IN (SELECT id FROM bus_depots WHERE branch_id IN (SELECT id FROM tmp_v198_branches)) OR route_id IN (SELECT id FROM bus_crossing_routes WHERE from_depot_id IN (SELECT id FROM bus_depots WHERE branch_id IN (SELECT id FROM tmp_v198_branches)) OR to_depot_id IN (SELECT id FROM bus_depots WHERE branch_id IN (SELECT id FROM tmp_v198_branches)));
INSERT IGNORE INTO backup_20261129b_bus_crossing_routes SELECT * FROM bus_crossing_routes WHERE from_depot_id IN (SELECT id FROM bus_depots WHERE branch_id IN (SELECT id FROM tmp_v198_branches)) OR to_depot_id IN (SELECT id FROM bus_depots WHERE branch_id IN (SELECT id FROM tmp_v198_branches));
INSERT IGNORE INTO backup_20261129b_bus_depots SELECT * FROM bus_depots WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_rate_master SELECT * FROM rate_master WHERE route_id IN (SELECT id FROM master_routes WHERE booking_branch_id IN (SELECT id FROM tmp_v198_branches) OR delivery_branch_id IN (SELECT id FROM tmp_v198_branches));
INSERT IGNORE INTO backup_20261129b_master_routes SELECT * FROM master_routes WHERE booking_branch_id IN (SELECT id FROM tmp_v198_branches) OR delivery_branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_cash_handovers SELECT * FROM cash_handovers WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_wallet_transactions SELECT * FROM wallet_transactions WHERE wallet_id IN (SELECT id FROM tmp_v198_wallets);
INSERT IGNORE INTO backup_20261129b_wallet_recharge_orders SELECT * FROM wallet_recharge_orders WHERE wallet_id IN (SELECT id FROM tmp_v198_wallets) OR branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_wallet_topup_requests SELECT * FROM wallet_topup_requests WHERE wallet_id IN (SELECT id FROM tmp_v198_wallets) OR branch_id IN (SELECT id FROM tmp_v198_branches);
INSERT IGNORE INTO backup_20261129b_wallets SELECT * FROM wallets WHERE id IN (SELECT id FROM tmp_v198_wallets);
INSERT IGNORE INTO backup_20261129b_address_distance SELECT * FROM address_distance WHERE address_type = 'BRANCH' AND (from_id IN (SELECT id FROM tmp_v198_branches) OR to_id IN (SELECT id FROM tmp_v198_branches));
INSERT IGNORE INTO backup_20261129b_kyc_document_files SELECT * FROM kyc_document_files WHERE document_id IN (SELECT id FROM tmp_v198_kyc_docs);
INSERT IGNORE INTO backup_20261129b_kyc_documents SELECT * FROM kyc_documents WHERE profile_id IN (SELECT id FROM tmp_v198_kyc);
INSERT IGNORE INTO backup_20261129b_kyc_otps SELECT * FROM kyc_otps WHERE profile_id IN (SELECT id FROM tmp_v198_kyc);
INSERT IGNORE INTO backup_20261129b_kyc_profiles SELECT * FROM kyc_profiles WHERE id IN (SELECT id FROM tmp_v198_kyc);
INSERT IGNORE INTO backup_20261129b_notifications SELECT * FROM notifications WHERE recipient_user_id IN (SELECT id FROM tmp_v198_users);
INSERT IGNORE INTO backup_20261129b_user_roles SELECT * FROM user_roles WHERE user_id IN (SELECT id FROM tmp_v198_users);
INSERT IGNORE INTO backup_20261129b_user_company_roles SELECT * FROM user_company_roles WHERE user_id IN (SELECT id FROM tmp_v198_users);
INSERT IGNORE INTO backup_20261129b_user_sessions SELECT * FROM user_sessions WHERE user_id IN (SELECT id FROM tmp_v198_users);
INSERT IGNORE INTO backup_20261129b_refresh_tokens SELECT * FROM refresh_tokens WHERE user_id IN (SELECT id FROM tmp_v198_users);
INSERT IGNORE INTO backup_20261129b_password_reset_tokens SELECT * FROM password_reset_tokens WHERE user_id IN (SELECT id FROM tmp_v198_users);
INSERT IGNORE INTO backup_20261129b_email_verification_tokens SELECT * FROM email_verification_tokens WHERE user_id IN (SELECT id FROM tmp_v198_users);
INSERT IGNORE INTO backup_20261129b_user_permission_overrides SELECT * FROM user_permission_overrides WHERE user_id IN (SELECT id FROM tmp_v198_users);
INSERT IGNORE INTO backup_20261129b_users SELECT * FROM users WHERE id IN (SELECT id FROM tmp_v198_users);
INSERT IGNORE INTO backup_20261129b_branches SELECT * FROM branches WHERE id IN (SELECT id FROM tmp_v198_branches);

-- ---- delete -------------------------------------------------------------------------------------------------------------
SET FOREIGN_KEY_CHECKS = 0;
DELETE FROM branch_courier_access WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM branch_pincode_mapping WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM branch_shipment_sequences WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM released_shipment_numbers WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM district_level_freight WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM pdp_billing_settings WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM pdp_earnings WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM pdp_statements WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM pdp_rate_slabs WHERE rate_id IN (SELECT id FROM pdp_rate_cards WHERE branch_id IN (SELECT id FROM tmp_v198_branches));
DELETE FROM pdp_rate_cards WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM vehicles WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM bus_crossing_route_stops WHERE depot_id IN (SELECT id FROM bus_depots WHERE branch_id IN (SELECT id FROM tmp_v198_branches)) OR route_id IN (SELECT id FROM bus_crossing_routes WHERE from_depot_id IN (SELECT id FROM bus_depots WHERE branch_id IN (SELECT id FROM tmp_v198_branches)) OR to_depot_id IN (SELECT id FROM bus_depots WHERE branch_id IN (SELECT id FROM tmp_v198_branches)));
DELETE FROM bus_crossing_routes WHERE from_depot_id IN (SELECT id FROM bus_depots WHERE branch_id IN (SELECT id FROM tmp_v198_branches)) OR to_depot_id IN (SELECT id FROM bus_depots WHERE branch_id IN (SELECT id FROM tmp_v198_branches));
DELETE FROM bus_depots WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM rate_master WHERE route_id IN (SELECT id FROM master_routes WHERE booking_branch_id IN (SELECT id FROM tmp_v198_branches) OR delivery_branch_id IN (SELECT id FROM tmp_v198_branches));
DELETE FROM master_routes WHERE booking_branch_id IN (SELECT id FROM tmp_v198_branches) OR delivery_branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM cash_handovers WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM wallet_transactions WHERE wallet_id IN (SELECT id FROM tmp_v198_wallets);
DELETE FROM wallet_recharge_orders WHERE wallet_id IN (SELECT id FROM tmp_v198_wallets) OR branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM wallet_topup_requests WHERE wallet_id IN (SELECT id FROM tmp_v198_wallets) OR branch_id IN (SELECT id FROM tmp_v198_branches);
DELETE FROM wallets WHERE id IN (SELECT id FROM tmp_v198_wallets);
DELETE FROM address_distance WHERE address_type = 'BRANCH' AND (from_id IN (SELECT id FROM tmp_v198_branches) OR to_id IN (SELECT id FROM tmp_v198_branches));
DELETE FROM kyc_document_files WHERE document_id IN (SELECT id FROM tmp_v198_kyc_docs);
DELETE FROM kyc_documents WHERE profile_id IN (SELECT id FROM tmp_v198_kyc);
DELETE FROM kyc_otps WHERE profile_id IN (SELECT id FROM tmp_v198_kyc);
DELETE FROM kyc_profiles WHERE id IN (SELECT id FROM tmp_v198_kyc);
DELETE FROM notifications WHERE recipient_user_id IN (SELECT id FROM tmp_v198_users);
DELETE FROM user_roles WHERE user_id IN (SELECT id FROM tmp_v198_users);
DELETE FROM user_company_roles WHERE user_id IN (SELECT id FROM tmp_v198_users);
DELETE FROM user_sessions WHERE user_id IN (SELECT id FROM tmp_v198_users);
DELETE FROM refresh_tokens WHERE user_id IN (SELECT id FROM tmp_v198_users);
DELETE FROM password_reset_tokens WHERE user_id IN (SELECT id FROM tmp_v198_users);
DELETE FROM email_verification_tokens WHERE user_id IN (SELECT id FROM tmp_v198_users);
DELETE FROM user_permission_overrides WHERE user_id IN (SELECT id FROM tmp_v198_users);
DELETE FROM users WHERE id IN (SELECT id FROM tmp_v198_users);
DELETE FROM branches WHERE id IN (SELECT id FROM tmp_v198_branches);
-- Admins attached to a deleted branch keep their login; their branch / hub link is cleared.
UPDATE users SET branch_id = NULL WHERE branch_id IN (SELECT id FROM tmp_v198_branches);
UPDATE users SET hub_id = NULL WHERE hub_id IN (SELECT id FROM tmp_v198_branches);
UPDATE branches SET assigned_hub_id = NULL WHERE assigned_hub_id IN (SELECT id FROM tmp_v198_branches);
SET FOREIGN_KEY_CHECKS = 1;

CALL v198_count_orphans('after');
DROP PROCEDURE v198_count_orphans;
DROP TABLE tmp_v198_orphans;
DROP TABLE tmp_v198_branches;
DROP TABLE tmp_v198_users;
DROP TABLE tmp_v198_wallets;
DROP TABLE tmp_v198_kyc;
DROP TABLE tmp_v198_kyc_docs;
