-- =============================================================================
-- V202 — Delete every shipment (owner, 2026-11-30)
--
-- The owner asked to delete all shipment orders on the server (today *.dev.occplsoftech.com, the one server, which
-- becomes production — MEMORY/PRODUCTION.md), with everything tied to them, keeping a backup.
--
-- Deleted (all rows): shipments, their items, charges, status history, documents, assets, Charges Master picks,
-- payments, SLA breaches, exceptions, bus crossings (with stops), e-way bills, delivery runs (DRS) and dispatch OTPs,
-- POD checks, crossings, hub out-scans, manifests (Loading Sheets / THC), released shipment numbers; customer invoices
-- (with lines and payments: every line is a shipment).
-- Deleted (rows tied to a shipment): pickup requests and portal bookings that became a shipment (with the booking's
-- photos and the portal orders booked through it), follow-ups (with history) and support tickets (with messages,
-- attachments and histories) about a shipment, communication log lines of a shipment, and the wallet ledger lines of a
-- shipment or portal booking (booking debits, refunds, COD). Each wallet's balance gives back what those lines moved,
-- so a branch / customer wallet is where it would be without the deleted bookings.
-- Kept: customers, branches, users, wallets (with their recharges and other ledger lines), cash handovers, masters,
-- rates and tariffs, Charges Master, settings, audit and activity logs, notifications, and the number counters
-- (branch_shipment_sequences: AWB / shipment numbers are never reused).
--
-- Backup: every row deleted (and every wallet changed, as it was) is first copied to backup_20261130_<table>.
-- Safety: every single-column foreign key is counted for loose references before and after the deletes; if the deletes
-- leave anything pointing at a deleted row, the migration fails and the copies and deletes are rolled back together
-- (only the empty backup tables stay). Same method as V197.
-- =============================================================================

-- ---- backup tables (empty copies of the structure) -----------------------------------------------------------------
CREATE TABLE IF NOT EXISTS backup_20261130_shipments LIKE shipments;
CREATE TABLE IF NOT EXISTS backup_20261130_shipment_items LIKE shipment_items;
CREATE TABLE IF NOT EXISTS backup_20261130_shipment_charges LIKE shipment_charges;
CREATE TABLE IF NOT EXISTS backup_20261130_shipment_status_history LIKE shipment_status_history;
CREATE TABLE IF NOT EXISTS backup_20261130_shipment_documents LIKE shipment_documents;
CREATE TABLE IF NOT EXISTS backup_20261130_shipment_assets LIKE shipment_assets;
CREATE TABLE IF NOT EXISTS backup_20261130_shipment_booking_charges LIKE shipment_booking_charges;
CREATE TABLE IF NOT EXISTS backup_20261130_shipment_payments LIKE shipment_payments;
CREATE TABLE IF NOT EXISTS backup_20261130_shipment_sla_breaches LIKE shipment_sla_breaches;
CREATE TABLE IF NOT EXISTS backup_20261130_shipment_exceptions LIKE shipment_exceptions;
CREATE TABLE IF NOT EXISTS backup_20261130_shipment_bus_crossings LIKE shipment_bus_crossings;
CREATE TABLE IF NOT EXISTS backup_20261130_shipment_bus_crossing_stops LIKE shipment_bus_crossing_stops;
CREATE TABLE IF NOT EXISTS backup_20261130_eway_bill LIKE eway_bill;
CREATE TABLE IF NOT EXISTS backup_20261130_delivery_assignment LIKE delivery_assignment;
CREATE TABLE IF NOT EXISTS backup_20261130_delivery_dispatch_otp LIKE delivery_dispatch_otp;
CREATE TABLE IF NOT EXISTS backup_20261130_pod_verification LIKE pod_verification;
CREATE TABLE IF NOT EXISTS backup_20261130_crossing_details LIKE crossing_details;
CREATE TABLE IF NOT EXISTS backup_20261130_hub_out_scans LIKE hub_out_scans;
CREATE TABLE IF NOT EXISTS backup_20261130_manifests LIKE manifests;
CREATE TABLE IF NOT EXISTS backup_20261130_released_shipment_numbers LIKE released_shipment_numbers;
CREATE TABLE IF NOT EXISTS backup_20261130_customer_invoices LIKE customer_invoices;
CREATE TABLE IF NOT EXISTS backup_20261130_customer_invoice_lines LIKE customer_invoice_lines;
CREATE TABLE IF NOT EXISTS backup_20261130_customer_invoice_payments LIKE customer_invoice_payments;
CREATE TABLE IF NOT EXISTS backup_20261130_pickup_requests LIKE pickup_requests;
CREATE TABLE IF NOT EXISTS backup_20261130_portal_bookings LIKE portal_bookings;
CREATE TABLE IF NOT EXISTS backup_20261130_portal_booking_photos LIKE portal_booking_photos;
CREATE TABLE IF NOT EXISTS backup_20261130_portal_booking_photo_files LIKE portal_booking_photo_files;
CREATE TABLE IF NOT EXISTS backup_20261130_portal_orders LIKE portal_orders;
CREATE TABLE IF NOT EXISTS backup_20261130_follow_up LIKE follow_up;
CREATE TABLE IF NOT EXISTS backup_20261130_follow_up_history LIKE follow_up_history;
CREATE TABLE IF NOT EXISTS backup_20261130_tickets LIKE tickets;
CREATE TABLE IF NOT EXISTS backup_20261130_ticket_messages LIKE ticket_messages;
CREATE TABLE IF NOT EXISTS backup_20261130_ticket_attachments LIKE ticket_attachments;
CREATE TABLE IF NOT EXISTS backup_20261130_ticket_status_history LIKE ticket_status_history;
CREATE TABLE IF NOT EXISTS backup_20261130_ticket_assignment_history LIKE ticket_assignment_history;
CREATE TABLE IF NOT EXISTS backup_20261130_communication_log LIKE communication_log;
CREATE TABLE IF NOT EXISTS backup_20261130_wallet_transactions LIKE wallet_transactions;
CREATE TABLE IF NOT EXISTS backup_20261130_wallets LIKE wallets;

-- ---- the orphan check (as V197) ---------------------------------------------------------------------------------------
DROP PROCEDURE IF EXISTS v202_count_orphans;
CREATE PROCEDURE v202_count_orphans(IN phase VARCHAR(10))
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
            INSERT INTO tmp_v202_orphans (fk, n) VALUES (CONCAT(t, '.', c), @orphans);
        ELSE
            SET was = (SELECT n FROM tmp_v202_orphans WHERE fk = CONCAT(t, '.', c));
            IF @orphans > IFNULL(was, 0) THEN
                SET @msg = CONCAT('V202: ', @orphans - IFNULL(was, 0), ' row(s) of ', t, '.', c,
                                  ' would point at a deleted ', rt, ' row; nothing was deleted');
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = @msg;
            END IF;
        END IF;
    END LOOP;
    CLOSE fks;
END;

-- ---- what goes, in some tables ----------------------------------------------------------------------------------------
CREATE TEMPORARY TABLE tmp_v202_portal (id BINARY(16) PRIMARY KEY);
INSERT INTO tmp_v202_portal SELECT id FROM portal_bookings WHERE shipment_id IS NOT NULL;

CREATE TEMPORARY TABLE tmp_v202_photos (id BINARY(16) PRIMARY KEY);
INSERT INTO tmp_v202_photos SELECT id FROM portal_booking_photos WHERE booking_id IN (SELECT id FROM tmp_v202_portal);

CREATE TEMPORARY TABLE tmp_v202_follow (id BINARY(16) PRIMARY KEY);
INSERT INTO tmp_v202_follow SELECT id FROM follow_up WHERE shipment_id IS NOT NULL;

CREATE TEMPORARY TABLE tmp_v202_tickets (id BINARY(16) PRIMARY KEY);
INSERT INTO tmp_v202_tickets SELECT id FROM tickets WHERE related_shipment_id IS NOT NULL;

CREATE TEMPORARY TABLE tmp_v202_ledger (id BINARY(16) PRIMARY KEY);
INSERT INTO tmp_v202_ledger SELECT id FROM wallet_transactions WHERE reference_type IN ('SHIPMENT', 'PORTAL_BOOKING');

-- What each wallet gives back: credits taken off, debits put back.
CREATE TEMPORARY TABLE tmp_v202_wallet_back (wallet_id BINARY(16) PRIMARY KEY, back DECIMAL(19,4) NOT NULL);
INSERT INTO tmp_v202_wallet_back
SELECT wallet_id, SUM(CASE WHEN transaction_type = 'DR' THEN amount ELSE -amount END)
FROM wallet_transactions WHERE id IN (SELECT id FROM tmp_v202_ledger) GROUP BY wallet_id;

CREATE TEMPORARY TABLE tmp_v202_orphans (fk VARCHAR(140) PRIMARY KEY, n BIGINT NOT NULL);
CALL v202_count_orphans('before');

-- ---- backup copies --------------------------------------------------------------------------------------------------
INSERT IGNORE INTO backup_20261130_shipments SELECT * FROM shipments;
INSERT IGNORE INTO backup_20261130_shipment_items SELECT * FROM shipment_items;
INSERT IGNORE INTO backup_20261130_shipment_charges SELECT * FROM shipment_charges;
INSERT IGNORE INTO backup_20261130_shipment_status_history SELECT * FROM shipment_status_history;
INSERT IGNORE INTO backup_20261130_shipment_documents SELECT * FROM shipment_documents;
INSERT IGNORE INTO backup_20261130_shipment_assets SELECT * FROM shipment_assets;
INSERT IGNORE INTO backup_20261130_shipment_booking_charges SELECT * FROM shipment_booking_charges;
INSERT IGNORE INTO backup_20261130_shipment_payments SELECT * FROM shipment_payments;
INSERT IGNORE INTO backup_20261130_shipment_sla_breaches SELECT * FROM shipment_sla_breaches;
INSERT IGNORE INTO backup_20261130_shipment_exceptions SELECT * FROM shipment_exceptions;
INSERT IGNORE INTO backup_20261130_shipment_bus_crossings SELECT * FROM shipment_bus_crossings;
INSERT IGNORE INTO backup_20261130_shipment_bus_crossing_stops SELECT * FROM shipment_bus_crossing_stops;
INSERT IGNORE INTO backup_20261130_eway_bill SELECT * FROM eway_bill;
INSERT IGNORE INTO backup_20261130_delivery_assignment SELECT * FROM delivery_assignment;
INSERT IGNORE INTO backup_20261130_delivery_dispatch_otp SELECT * FROM delivery_dispatch_otp;
INSERT IGNORE INTO backup_20261130_pod_verification SELECT * FROM pod_verification;
INSERT IGNORE INTO backup_20261130_crossing_details SELECT * FROM crossing_details;
INSERT IGNORE INTO backup_20261130_hub_out_scans SELECT * FROM hub_out_scans;
INSERT IGNORE INTO backup_20261130_manifests SELECT * FROM manifests;
INSERT IGNORE INTO backup_20261130_released_shipment_numbers SELECT * FROM released_shipment_numbers;
INSERT IGNORE INTO backup_20261130_customer_invoices SELECT * FROM customer_invoices;
INSERT IGNORE INTO backup_20261130_customer_invoice_lines SELECT * FROM customer_invoice_lines;
INSERT IGNORE INTO backup_20261130_customer_invoice_payments SELECT * FROM customer_invoice_payments;
INSERT IGNORE INTO backup_20261130_pickup_requests SELECT * FROM pickup_requests WHERE shipment_id IS NOT NULL;
INSERT IGNORE INTO backup_20261130_portal_bookings SELECT * FROM portal_bookings WHERE id IN (SELECT id FROM tmp_v202_portal);
INSERT IGNORE INTO backup_20261130_portal_booking_photos SELECT * FROM portal_booking_photos WHERE id IN (SELECT id FROM tmp_v202_photos);
INSERT IGNORE INTO backup_20261130_portal_booking_photo_files SELECT * FROM portal_booking_photo_files WHERE photo_id IN (SELECT id FROM tmp_v202_photos);
INSERT IGNORE INTO backup_20261130_portal_orders SELECT * FROM portal_orders WHERE booking_id IN (SELECT id FROM tmp_v202_portal);
INSERT IGNORE INTO backup_20261130_follow_up SELECT * FROM follow_up WHERE id IN (SELECT id FROM tmp_v202_follow);
INSERT IGNORE INTO backup_20261130_follow_up_history SELECT * FROM follow_up_history WHERE follow_up_id IN (SELECT id FROM tmp_v202_follow);
INSERT IGNORE INTO backup_20261130_tickets SELECT * FROM tickets WHERE id IN (SELECT id FROM tmp_v202_tickets);
INSERT IGNORE INTO backup_20261130_ticket_messages SELECT * FROM ticket_messages WHERE ticket_id IN (SELECT id FROM tmp_v202_tickets);
INSERT IGNORE INTO backup_20261130_ticket_attachments SELECT * FROM ticket_attachments WHERE ticket_id IN (SELECT id FROM tmp_v202_tickets);
INSERT IGNORE INTO backup_20261130_ticket_status_history SELECT * FROM ticket_status_history WHERE ticket_id IN (SELECT id FROM tmp_v202_tickets);
INSERT IGNORE INTO backup_20261130_ticket_assignment_history SELECT * FROM ticket_assignment_history WHERE ticket_id IN (SELECT id FROM tmp_v202_tickets);
INSERT IGNORE INTO backup_20261130_communication_log SELECT * FROM communication_log WHERE shipment_id IS NOT NULL;
INSERT IGNORE INTO backup_20261130_wallet_transactions SELECT * FROM wallet_transactions WHERE id IN (SELECT id FROM tmp_v202_ledger);
INSERT IGNORE INTO backup_20261130_wallets SELECT * FROM wallets WHERE id IN (SELECT wallet_id FROM tmp_v202_wallet_back);

-- ---- delete -------------------------------------------------------------------------------------------------------------
SET FOREIGN_KEY_CHECKS = 0;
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
DELETE FROM customer_invoices;
DELETE FROM customer_invoice_lines;
DELETE FROM customer_invoice_payments;
DELETE FROM pickup_requests WHERE shipment_id IS NOT NULL;
DELETE FROM portal_orders WHERE booking_id IN (SELECT id FROM tmp_v202_portal);
DELETE FROM portal_booking_photo_files WHERE photo_id IN (SELECT id FROM tmp_v202_photos);
DELETE FROM portal_booking_photos WHERE id IN (SELECT id FROM tmp_v202_photos);
DELETE FROM portal_bookings WHERE id IN (SELECT id FROM tmp_v202_portal);
DELETE FROM follow_up_history WHERE follow_up_id IN (SELECT id FROM tmp_v202_follow);
DELETE FROM follow_up WHERE id IN (SELECT id FROM tmp_v202_follow);
DELETE FROM ticket_messages WHERE ticket_id IN (SELECT id FROM tmp_v202_tickets);
DELETE FROM ticket_attachments WHERE ticket_id IN (SELECT id FROM tmp_v202_tickets);
DELETE FROM ticket_status_history WHERE ticket_id IN (SELECT id FROM tmp_v202_tickets);
DELETE FROM ticket_assignment_history WHERE ticket_id IN (SELECT id FROM tmp_v202_tickets);
DELETE FROM tickets WHERE id IN (SELECT id FROM tmp_v202_tickets);
DELETE FROM communication_log WHERE shipment_id IS NOT NULL;
DELETE FROM wallet_transactions WHERE id IN (SELECT id FROM tmp_v202_ledger);
UPDATE wallets w JOIN tmp_v202_wallet_back b ON b.wallet_id = w.id
SET w.available_balance = w.available_balance + b.back, w.updated_at = UTC_TIMESTAMP(6), w.version = w.version + 1;
SET FOREIGN_KEY_CHECKS = 1;

CALL v202_count_orphans('after');
DROP PROCEDURE v202_count_orphans;
DROP TEMPORARY TABLE tmp_v202_orphans;
DROP TEMPORARY TABLE tmp_v202_wallet_back;
DROP TEMPORARY TABLE tmp_v202_ledger;
DROP TEMPORARY TABLE tmp_v202_tickets;
DROP TEMPORARY TABLE tmp_v202_follow;
DROP TEMPORARY TABLE tmp_v202_photos;
DROP TEMPORARY TABLE tmp_v202_portal;
