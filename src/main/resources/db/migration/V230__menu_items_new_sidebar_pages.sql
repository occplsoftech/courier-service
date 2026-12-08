-- =============================================================================
-- V230 — Menu tree: the sidebar pages added since V203 (Partner Applications, Branch Customers, Old Software Status
-- Check, Delivery People Map, and the MIS group: MIS, Account MIS, Shipment Report). Generated from courier-web
-- navigation.config.ts, node ids as codes, as V203. Assign Permissions now builds its tree from the sidebar itself;
-- these rows keep User Permissions and the menu-visibility routes complete. Idempotent.
-- =============================================================================

SET @now = UTC_TIMESTAMP(6);

INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'mis', 'MIS', 'table_view', NULL, NULL, 21, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'mis');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'partner-applications', 'Partner Applications', 'handshake', '/partner-applications', 'PARTNER_APPLICATION', 10, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'partner-applications' OR (x.deleted = FALSE AND x.route = '/partner-applications'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'branch-customers', 'Branch Customers', 'account_tree', '/business-customer/branch-customers', NULL, 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'business-customer' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'branch-customers' OR (x.deleted = FALSE AND x.route = '/business-customer/branch-customers'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'old-status-check', 'Old Software Status Check', 'fact_check', '/shipments/old-status-check', NULL, 9, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'occpl-operation' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'old-status-check' OR (x.deleted = FALSE AND x.route = '/shipments/old-status-check'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'delivery-tracking', 'Delivery People Map', 'map', '/delivery-tracking', 'DELIVERY_TRACKING', 13, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'delivery-tracking' OR (x.deleted = FALSE AND x.route = '/delivery-tracking'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'mis-mis', 'MIS', 'table_rows', '/mis/mis', NULL, 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'mis' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'mis-mis' OR (x.deleted = FALSE AND x.route = '/mis/mis'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'mis-account', 'Account MIS', 'account_balance', '/mis/account', NULL, 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'mis' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'mis-account' OR (x.deleted = FALSE AND x.route = '/mis/account'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'mis-shipment', 'Shipment Report', 'local_shipping', '/mis/shipment', NULL, 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'mis' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'mis-shipment' OR (x.deleted = FALSE AND x.route = '/mis/shipment'));
