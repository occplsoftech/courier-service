-- =============================================================================
-- V203 — Menu tree catches up with the sidebar.
--
-- Role and user permission screens list menu_items (V84), but pages added since (Credit and Cash Shipment, Scan,
-- Delivery Updation, Generate DRS, the imports, masters, MSRTC, support, reports…) were never added: 86 of the
-- sidebar's 134 pages were missing. This adds every sidebar page and group (courier-web navigation.config.ts, ids as
-- codes) not already listed by code or route. A page that checks a permission names that permission's module, so its
-- checkboxes govern it; a page shown by role alone has no module (listed, not grantable). Idempotent.
-- =============================================================================

SET @now = UTC_TIMESTAMP(6);

-- top level: groups and pages
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'dashboard', 'Dashboard', 'dashboard', '/dashboard', NULL, 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'dashboard' OR (x.deleted = FALSE AND x.route = '/dashboard'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'my-kyc', 'My KYC', 'verified_user', '/kyc', NULL, 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'my-kyc' OR (x.deleted = FALSE AND x.route = '/kyc'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'platform', 'Platform', 'travel_explore', NULL, NULL, 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'platform');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'administration', 'Administration', 'admin_panel_settings', NULL, NULL, 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'administration');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'customers', 'Customers', 'contacts', '/customers', 'CUSTOMER', 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'customers' OR (x.deleted = FALSE AND x.route = '/customers'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'pdp-management', 'Pickup Delivery Partner Management', 'handshake', NULL, NULL, 6, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pdp-management');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'business-customer', 'Business Customer', 'business_center', NULL, NULL, 7, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'business-customer');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'zone-tariff', 'Zone Tariff', 'travel_explore', NULL, NULL, 8, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'zone-tariff');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'rate-master', 'Rate Master', 'price_change', NULL, NULL, 9, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'rate-master');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'address-distance', 'Address Distance', 'social_distance', '/distances', NULL, 10, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'address-distance' OR (x.deleted = FALSE AND x.route = '/distances'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'charges', 'Charges Master', 'toll', '/charges-master', NULL, 11, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'charges' OR (x.deleted = FALSE AND x.route = '/charges-master'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'masters', 'Masters', 'inventory_2', NULL, NULL, 12, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'masters');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'occpl-operation', 'OCCPL Operation', 'rocket_launch', NULL, NULL, 13, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'occpl-operation');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'operations', 'Operations', 'local_shipping', NULL, NULL, 14, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'operations');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'msrtc', 'MSRTC', 'directions_bus', NULL, NULL, 15, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'msrtc');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'hub-operations', 'Hub Operations', 'hub', NULL, NULL, 16, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'hub-operations');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'finance', 'Finance', 'account_balance', NULL, NULL, 17, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'finance');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'follow-up', 'Follow-ups', 'event_repeat', NULL, NULL, 18, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'follow-up');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'support', 'Ticket Support', 'support_agent', NULL, NULL, 19, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'support');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'communication', 'Communication Center', 'forum', NULL, NULL, 20, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'communication');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'reports', 'Reports', 'insights', NULL, NULL, 21, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'reports');
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'settings', 'Settings', 'settings', '/settings', 'SETTINGS', 22, TRUE, TRUE, @now, @now, FALSE, 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'settings' OR (x.deleted = FALSE AND x.route = '/settings'));

-- Platform
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'platform-dashboard', 'Platform Dashboard', 'monitoring', '/platform/dashboard', 'DASHBOARD', 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'platform' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'platform-dashboard' OR (x.deleted = FALSE AND x.route = '/platform/dashboard'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'platform-bookings', 'All Bookings', 'local_shipping', '/platform/bookings', 'DASHBOARD', 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'platform' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'platform-bookings' OR (x.deleted = FALSE AND x.route = '/platform/bookings'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'companies', 'Companies', 'domain', '/companies', 'COMPANY', 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'platform' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'companies' OR (x.deleted = FALSE AND x.route = '/companies'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'subscription-plans', 'Subscription Plans', 'workspace_premium', '/subscription-plans', 'SUBSCRIPTION', 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'platform' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'subscription-plans' OR (x.deleted = FALSE AND x.route = '/subscription-plans'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'super-admins', 'Platform Operators', 'shield_person', '/platform/users', 'SUPER_ADMIN_USER', 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'platform' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'super-admins' OR (x.deleted = FALSE AND x.route = '/platform/users'));

-- Administration
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'users', 'Users', 'group', '/users', 'USER', 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'users' OR (x.deleted = FALSE AND x.route = '/users'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'departments', 'Departments', 'apartment', '/departments', 'DEPARTMENT', 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'departments' OR (x.deleted = FALSE AND x.route = '/departments'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'roles', 'Roles', 'badge', '/roles', 'ROLE', 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'roles' OR (x.deleted = FALSE AND x.route = '/roles'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'permissions', 'Permissions', 'key', '/permissions', 'PERMISSION', 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'permissions' OR (x.deleted = FALSE AND x.route = '/permissions'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'permission-assign', 'Assign Permissions', 'rule', '/permissions/assign', 'PERMISSION', 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'permission-assign' OR (x.deleted = FALSE AND x.route = '/permissions/assign'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'user-permissions', 'User Permissions', 'checklist', '/permissions/users', 'MENU', 6, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'user-permissions' OR (x.deleted = FALSE AND x.route = '/permissions/users'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'branches', 'Branches', 'store', '/branches', 'BRANCH', 7, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'branches' OR (x.deleted = FALSE AND x.route = '/branches'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'import-old-branches', 'Import Old Branches', 'upload_file', '/branches/import-old', NULL, 8, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'import-old-branches' OR (x.deleted = FALSE AND x.route = '/branches/import-old'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'hubs', 'Hubs', 'hub', '/hubs', 'HUB', 9, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'hubs' OR (x.deleted = FALSE AND x.route = '/hubs'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'kyc-review', 'KYC Review', 'fact_check', '/kyc/review', NULL, 10, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'kyc-review' OR (x.deleted = FALSE AND x.route = '/kyc/review'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'courier-integrations', 'Courier Integrations', 'local_shipping', '/courier-integrations', NULL, 11, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'courier-integrations' OR (x.deleted = FALSE AND x.route = '/courier-integrations'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'company-settings', 'Company Settings', 'tune', '/settings', 'SETTINGS', 12, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'company-settings' OR (x.deleted = FALSE AND x.route = '/settings'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'activity-log', 'Activity Log', 'history', '/activity-logs', 'AUDIT', 13, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'activity-log' OR (x.deleted = FALSE AND x.route = '/activity-logs'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'user-activity', 'User Activity', 'person_search', '/activity-logs/users', 'AUDIT', 14, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'administration' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'user-activity' OR (x.deleted = FALSE AND x.route = '/activity-logs/users'));

-- Pickup Delivery Partner Management
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pdp-partners', 'Partners', 'groups', '/pdp/partners', 'PDP', 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'pdp-management' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pdp-partners' OR (x.deleted = FALSE AND x.route = '/pdp/partners'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pdp-rates', 'Partner Rates', 'request_quote', '/pdp/rates', 'PDP_RATE', 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'pdp-management' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pdp-rates' OR (x.deleted = FALSE AND x.route = '/pdp/rates'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pdp-pickups', 'Pickup Requests', 'inventory_2', '/pdp/pickups', 'PICKUP', 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'pdp-management' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pdp-pickups' OR (x.deleted = FALSE AND x.route = '/pdp/pickups'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pdp-my-rates', 'My Rates', 'request_quote', '/pdp/my-rates', NULL, 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'pdp-management' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pdp-my-rates' OR (x.deleted = FALSE AND x.route = '/pdp/my-rates'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pdp-deliveries', 'Partner Deliveries', 'moving', '/pdp/deliveries', NULL, 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'pdp-management' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pdp-deliveries' OR (x.deleted = FALSE AND x.route = '/pdp/deliveries'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pdp-earnings', 'Partner Earnings', 'payments', '/pdp/earnings', NULL, 6, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'pdp-management' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pdp-earnings' OR (x.deleted = FALSE AND x.route = '/pdp/earnings'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pdp-billing', 'Partner Billing', 'receipt_long', '/pdp/billing', NULL, 7, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'pdp-management' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pdp-billing' OR (x.deleted = FALSE AND x.route = '/pdp/billing'));

-- Business Customer
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'business-dashboard', 'Dashboard', 'dashboard', '/business-customer/dashboard', 'CUSTOMER', 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'business-customer' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'business-dashboard' OR (x.deleted = FALSE AND x.route = '/business-customer/dashboard'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'business-customers', 'Customer', 'contacts', '/business-customer/customers', 'CUSTOMER', 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'business-customer' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'business-customers' OR (x.deleted = FALSE AND x.route = '/business-customer/customers'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'import-old-customers', 'Import Old Customers', 'upload_file', '/business-customer/import-old', NULL, 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'business-customer' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'import-old-customers' OR (x.deleted = FALSE AND x.route = '/business-customer/import-old'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pricing-zones', 'Pricing Zone', 'map', '/business-customer/pricing-zones', 'PRICING_ZONE', 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'business-customer' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pricing-zones' OR (x.deleted = FALSE AND x.route = '/business-customer/pricing-zones'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'customer-rates', 'Rate', 'request_quote', '/business-customer/rates', 'CUSTOMER_RATE', 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'business-customer' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'customer-rates' OR (x.deleted = FALSE AND x.route = '/business-customer/rates'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'customer-rate-structure-import', 'Import Rate Structure', 'upload_file', '/business-customer/rates/structure-import', NULL, 6, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'business-customer' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'customer-rate-structure-import' OR (x.deleted = FALSE AND x.route = '/business-customer/rates/structure-import'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'courier-access', 'Courier access', 'local_shipping', '/business-customer/courier-access', NULL, 7, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'business-customer' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'courier-access' OR (x.deleted = FALSE AND x.route = '/business-customer/courier-access'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'business-billing', 'Billing', 'receipt_long', '/business-customer/billing', 'CUSTOMER_BILLING', 8, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'business-customer' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'business-billing' OR (x.deleted = FALSE AND x.route = '/business-customer/billing'));

-- Zone Tariff
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'tariff-zones', 'Zones', 'map', '/zone-tariff/zones', 'TARIFF', 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'zone-tariff' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'tariff-zones' OR (x.deleted = FALSE AND x.route = '/zone-tariff/zones'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'global-regional-zones', 'Regional Zone', 'travel_explore', '/masters/regional-zones', NULL, 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'zone-tariff' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'global-regional-zones' OR (x.deleted = FALSE AND x.route = '/masters/regional-zones'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pincode-sheet', 'Pincode Master Sheet', 'table_view', '/zone-tariff/pincode-sheet', NULL, 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'zone-tariff' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pincode-sheet' OR (x.deleted = FALSE AND x.route = '/zone-tariff/pincode-sheet'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'tariff-rate-cards', 'Rate Cards', 'request_quote', '/zone-tariff/rate-cards', 'TARIFF', 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'zone-tariff' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'tariff-rate-cards' OR (x.deleted = FALSE AND x.route = '/zone-tariff/rate-cards'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'tariff-calculator', 'Calculator', 'calculate', '/zone-tariff/calculator', NULL, 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'zone-tariff' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'tariff-calculator' OR (x.deleted = FALSE AND x.route = '/zone-tariff/calculator'));

-- Rate Master
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'rates', 'Rate Cards', 'request_quote', '/rates', 'RATE_MASTER', 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'rate-master' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'rates' OR (x.deleted = FALSE AND x.route = '/rates'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'rate-calculator', 'Calculator', 'calculate', '/rates/calculator', 'RATE_MASTER', 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'rate-master' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'rate-calculator' OR (x.deleted = FALSE AND x.route = '/rates/calculator'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'freight-factor', 'Freight Factor', 'grid_on', '/freight-factors', NULL, 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'rate-master' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'freight-factor' OR (x.deleted = FALSE AND x.route = '/freight-factors'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'district-level-freight', 'District Level Freight', 'map', '/district-level-freight', NULL, 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'rate-master' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'district-level-freight' OR (x.deleted = FALSE AND x.route = '/district-level-freight'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'courier-markup', 'Courier Markup', 'percent', '/courier-markup', NULL, 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'rate-master' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'courier-markup' OR (x.deleted = FALSE AND x.route = '/courier-markup'));

-- Masters
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'global-countries', 'Country', 'public', '/masters/countries', NULL, 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'global-countries' OR (x.deleted = FALSE AND x.route = '/masters/countries'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'global-states', 'State', 'flag', '/masters/states', NULL, 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'global-states' OR (x.deleted = FALSE AND x.route = '/masters/states'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'global-districts', 'District', 'map', '/masters/districts', NULL, 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'global-districts' OR (x.deleted = FALSE AND x.route = '/masters/districts'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'global-cities', 'City', 'location_city', '/masters/cities', NULL, 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'global-cities' OR (x.deleted = FALSE AND x.route = '/masters/cities'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'global-areas', 'Area', 'pin_drop', '/masters/areas', NULL, 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'global-areas' OR (x.deleted = FALSE AND x.route = '/masters/areas'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'global-pincodes', 'Pincode', 'markunread_mailbox', '/masters/pincodes', NULL, 6, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'global-pincodes' OR (x.deleted = FALSE AND x.route = '/masters/pincodes'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'branch-pincode-mapping', 'Pincode Branch Mapping', 'pin_drop', '/masters/pincode-branch-mapping', NULL, 7, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'branch-pincode-mapping' OR (x.deleted = FALSE AND x.route = '/masters/pincode-branch-mapping'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'branch-hub-assignment', 'Assign Hub to Branch', 'hub', '/masters/branch-hub-assignment', NULL, 8, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'branch-hub-assignment' OR (x.deleted = FALSE AND x.route = '/masters/branch-hub-assignment'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'vehicle-types', 'Vehicle Type', 'local_shipping', '/masters/vehicle-types', 'MASTER_DATA', 9, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'vehicle-types' OR (x.deleted = FALSE AND x.route = '/masters/vehicle-types'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'vehicles', 'Vehicles', 'local_shipping', '/masters/vehicles', NULL, 10, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'vehicles' OR (x.deleted = FALSE AND x.route = '/masters/vehicles'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'co-loaders', 'Co-Loaders', 'local_shipping', '/masters/co-loaders', NULL, 11, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'co-loaders' OR (x.deleted = FALSE AND x.route = '/masters/co-loaders'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'package-types', 'Package Type', 'inventory_2', '/masters/package-types', 'MASTER_DATA', 12, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'package-types' OR (x.deleted = FALSE AND x.route = '/masters/package-types'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'service-types', 'Service Type', 'bolt', '/masters/service-types', 'MASTER_DATA', 13, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'service-types' OR (x.deleted = FALSE AND x.route = '/masters/service-types'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'payment-modes', 'Payment Mode', 'payments', '/masters/payment-modes', 'MASTER_DATA', 14, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'payment-modes' OR (x.deleted = FALSE AND x.route = '/masters/payment-modes'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'weight-slabs', 'Weight Slab', 'scale', '/masters/weight-slabs', 'MASTER_DATA', 15, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'weight-slabs' OR (x.deleted = FALSE AND x.route = '/masters/weight-slabs'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'routes', 'Route', 'route', '/masters/routes', 'ROUTE_MASTER', 16, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'masters' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'routes' OR (x.deleted = FALSE AND x.route = '/masters/routes'));

-- OCCPL Operation
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'domestic-cash-booking', 'Domestic (CASH) Shipment', 'receipt_long', '/shipments/domestic-cash', 'SHIPMENT', 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'occpl-operation' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'domestic-cash-booking' OR (x.deleted = FALSE AND x.route = '/shipments/domestic-cash'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'credit-booking', 'Credit Shipment', 'credit_card', '/shipments/credit', 'SHIPMENT', 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'occpl-operation' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'credit-booking' OR (x.deleted = FALSE AND x.route = '/shipments/credit'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'bulk-booking', 'Bulk Shipment Booking', 'upload_file', '/shipments/bulk-booking', 'SHIPMENT', 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'occpl-operation' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'bulk-booking' OR (x.deleted = FALSE AND x.route = '/shipments/bulk-booking'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'quick-booking', 'Quick Booking', 'bolt', '/shipments/quick-booking', 'SHIPMENT', 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'occpl-operation' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'quick-booking' OR (x.deleted = FALSE AND x.route = '/shipments/quick-booking'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'scan', 'Scan', 'qr_code_scanner', '/movement/scan', 'TRACKING', 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'occpl-operation' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'scan' OR (x.deleted = FALSE AND x.route = '/movement/scan'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'delivery-updation', 'Delivery Updation', 'local_shipping', '/movement/delivery-updation', 'DELIVERY', 6, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'occpl-operation' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'delivery-updation' OR (x.deleted = FALSE AND x.route = '/movement/delivery-updation'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'shipment-booking-report', 'Shipment Booking Report', 'summarize', '/shipments/booking-report', 'SHIPMENT', 7, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'occpl-operation' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'shipment-booking-report' OR (x.deleted = FALSE AND x.route = '/shipments/booking-report'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'import-old-shipments', 'Import Old Shipments', 'upload_file', '/shipments/import-old', NULL, 8, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'occpl-operation' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'import-old-shipments' OR (x.deleted = FALSE AND x.route = '/shipments/import-old'));

-- Operations
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'booking', 'Shipment Booking', 'add_box', '/shipments/new', 'SHIPMENT', 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'booking' OR (x.deleted = FALSE AND x.route = '/shipments/new'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'business-booking', 'Business Customer Booking', 'business_center', '/business-customer/booking', 'SHIPMENT', 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'business-booking' OR (x.deleted = FALSE AND x.route = '/business-customer/booking'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'shipment-search', 'Shipment Search', 'search', '/shipments', 'SHIPMENT', 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'shipment-search' OR (x.deleted = FALSE AND x.route = '/shipments'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'track', 'Track Shipment', 'my_location', '/track', 'SHIPMENT', 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'track' OR (x.deleted = FALSE AND x.route = '/track'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'manifest', 'Loading Sheet', 'qr_code_scanner', '/movement/loading-sheet', 'TRACKING', 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'manifest' OR (x.deleted = FALSE AND x.route = '/movement/loading-sheet'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'dispatch', 'Trip Hire Challan (THC)', 'outbound', '/movement/trip-hire-challan', 'MANIFEST', 6, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'dispatch' OR (x.deleted = FALSE AND x.route = '/movement/trip-hire-challan'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'receive', 'In Scan', 'move_to_inbox', '/movement/in-scan', 'MANIFEST', 7, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'receive' OR (x.deleted = FALSE AND x.route = '/movement/in-scan'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pending-delivery', 'Pending Delivery', 'pending_actions', '/movement/pending-delivery', 'DELIVERY', 8, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pending-delivery' OR (x.deleted = FALSE AND x.route = '/movement/pending-delivery'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'out-for-delivery', 'Generate DRS', 'directions_run', '/movement/out-for-delivery', 'DELIVERY', 9, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'out-for-delivery' OR (x.deleted = FALSE AND x.route = '/movement/out-for-delivery'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'delivery', 'Delivery', 'task_alt', '/movement/delivery', 'DELIVERY', 10, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'delivery' OR (x.deleted = FALSE AND x.route = '/movement/delivery'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'undelivered', 'Undelivered Shipments', 'report', '/movement/undelivered', 'DELIVERY', 11, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'undelivered' OR (x.deleted = FALSE AND x.route = '/movement/undelivered'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'returns', 'Returns (RTO)', 'assignment_return', '/movement/returns', 'DELIVERY', 12, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'returns' OR (x.deleted = FALSE AND x.route = '/movement/returns'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pod-review', 'POD Review', 'fact_check', '/movement/pod-review', NULL, 13, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pod-review' OR (x.deleted = FALSE AND x.route = '/movement/pod-review'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pod-company-upload', 'Upload POD (Company)', 'cloud_upload', '/movement/pod-company-upload', NULL, 14, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pod-company-upload' OR (x.deleted = FALSE AND x.route = '/movement/pod-company-upload'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'pod-bulk-upload', 'Bulk POD Upload', 'upload_file', '/movement/pod-bulk-upload', NULL, 15, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'pod-bulk-upload' OR (x.deleted = FALSE AND x.route = '/movement/pod-bulk-upload'));

-- MSRTC
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'msrtc-divisions', 'Divisions', 'account_tree', '/msrtc/divisions', NULL, 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'msrtc' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'msrtc-divisions' OR (x.deleted = FALSE AND x.route = '/msrtc/divisions'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'msrtc-bus-depots', 'Bus Depot / Station', 'warehouse', '/msrtc/bus-depots', NULL, 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'msrtc' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'msrtc-bus-depots' OR (x.deleted = FALSE AND x.route = '/msrtc/bus-depots'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'msrtc-crossings', 'Crossings', 'alt_route', '/msrtc/crossings', NULL, 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'msrtc' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'msrtc-crossings' OR (x.deleted = FALSE AND x.route = '/msrtc/crossings'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'msrtc-booking', 'MSRTC Shipment Booking', 'add_box', '/msrtc/shipments/new', 'SHIPMENT', 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'msrtc' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'msrtc-booking' OR (x.deleted = FALSE AND x.route = '/msrtc/shipments/new'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'msrtc-create-manifest', 'Create Manifest', 'qr_code_scanner', '/msrtc/create-manifest', 'MANIFEST', 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'msrtc' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'msrtc-create-manifest' OR (x.deleted = FALSE AND x.route = '/msrtc/create-manifest'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'msrtc-finalize-manifest', 'Finalize Manifest', 'outbound', '/msrtc/finalize-manifest', 'MANIFEST', 6, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'msrtc' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'msrtc-finalize-manifest' OR (x.deleted = FALSE AND x.route = '/msrtc/finalize-manifest'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'msrtc-in-scan', 'In Scan Manifest', 'move_to_inbox', '/msrtc/in-scan', 'MANIFEST', 7, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'msrtc' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'msrtc-in-scan' OR (x.deleted = FALSE AND x.route = '/msrtc/in-scan'));

-- Hub Operations
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'hub-dashboard', 'Dashboard', 'dashboard', '/hub-operations/dashboard', 'HUB', 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'hub-operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'hub-dashboard' OR (x.deleted = FALSE AND x.route = '/hub-operations/dashboard'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'hub-in-scan', 'In Scan', 'move_to_inbox', '/hub-operations/in-scan', 'HUB', 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'hub-operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'hub-in-scan' OR (x.deleted = FALSE AND x.route = '/hub-operations/in-scan'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'hub-shipments', 'Shipments At Hub', 'inventory_2', '/hub-operations/shipments', 'HUB', 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'hub-operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'hub-shipments' OR (x.deleted = FALSE AND x.route = '/hub-operations/shipments'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'hub-sorting', 'Sorting', 'sort', '/hub-operations/sorting', 'HUB', 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'hub-operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'hub-sorting' OR (x.deleted = FALSE AND x.route = '/hub-operations/sorting'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'hub-load-sheet', 'Load Sheets', 'qr_code_scanner', '/hub-operations/load-sheet', 'MANIFEST', 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'hub-operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'hub-load-sheet' OR (x.deleted = FALSE AND x.route = '/hub-operations/load-sheet'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'hub-out-scan', 'Out Scan', 'outbox', '/hub-operations/out-scan', 'HUB', 6, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'hub-operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'hub-out-scan' OR (x.deleted = FALSE AND x.route = '/hub-operations/out-scan'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'hub-dispatch', 'Dispatch', 'outbound', '/hub-operations/dispatch', 'HUB', 7, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'hub-operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'hub-dispatch' OR (x.deleted = FALSE AND x.route = '/hub-operations/dispatch'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'hub-exceptions', 'Exceptions', 'report_problem', '/hub-operations/exceptions', 'HUB', 8, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'hub-operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'hub-exceptions' OR (x.deleted = FALSE AND x.route = '/hub-operations/exceptions'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'hub-reports', 'Reports', 'summarize', '/hub-operations/reports', 'REPORT', 9, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'hub-operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'hub-reports' OR (x.deleted = FALSE AND x.route = '/hub-operations/reports'));

-- Finance
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'branch-wallet', 'Branch Wallet', 'account_balance_wallet', '/finance/branch-wallet', 'WALLET', 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'finance' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'branch-wallet' OR (x.deleted = FALSE AND x.route = '/finance/branch-wallet'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'wallet-transactions', 'Wallet Transactions', 'receipt', '/finance/branch-wallet/transactions', 'WALLET', 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'finance' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'wallet-transactions' OR (x.deleted = FALSE AND x.route = '/finance/branch-wallet/transactions'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'topup-requests', 'Top-up Requests', 'fact_check', '/finance/branch-wallet/topup-requests', 'WALLET', 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'finance' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'topup-requests' OR (x.deleted = FALSE AND x.route = '/finance/branch-wallet/topup-requests'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'wallet-recharge-report', 'Recharge Report', 'account_balance_wallet', '/finance/branch-wallet/recharge-report', 'WALLET', 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'finance' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'wallet-recharge-report' OR (x.deleted = FALSE AND x.route = '/finance/branch-wallet/recharge-report'));

-- Follow-ups
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'follow-up-list', 'Follow-ups', 'checklist', '/follow-ups', NULL, 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'follow-up' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'follow-up-list' OR (x.deleted = FALSE AND x.route = '/follow-ups'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'follow-up-new', 'Create Follow-up', 'add_box', '/follow-ups/new', NULL, 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'follow-up' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'follow-up-new' OR (x.deleted = FALSE AND x.route = '/follow-ups/new'));

-- Ticket Support
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'support-tickets', 'Tickets', 'confirmation_number', '/support/tickets', NULL, 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'support' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'support-tickets' OR (x.deleted = FALSE AND x.route = '/support/tickets'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'support-new-ticket', 'Raise Ticket', 'add_box', '/support/tickets/new', NULL, 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'support' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'support-new-ticket' OR (x.deleted = FALSE AND x.route = '/support/tickets/new'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'support-dashboard', 'Support Dashboard', 'dashboard', '/support/dashboard', NULL, 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'support' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'support-dashboard' OR (x.deleted = FALSE AND x.route = '/support/dashboard'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'support-categories', 'Categories', 'category', '/support/categories', NULL, 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'support' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'support-categories' OR (x.deleted = FALSE AND x.route = '/support/categories'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'support-sla-rules', 'SLA Rules', 'schedule', '/support/sla-rules', NULL, 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'support' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'support-sla-rules' OR (x.deleted = FALSE AND x.route = '/support/sla-rules'));

-- Communication Center
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'communication-dashboard', 'Dashboard', 'dashboard', '/communication/dashboard', NULL, 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'communication' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'communication-dashboard' OR (x.deleted = FALSE AND x.route = '/communication/dashboard'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'communication-settings', 'Channel Settings', 'tune', '/communication/settings', NULL, 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'communication' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'communication-settings' OR (x.deleted = FALSE AND x.route = '/communication/settings'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'communication-templates', 'Templates', 'description', '/communication/templates', NULL, 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'communication' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'communication-templates' OR (x.deleted = FALSE AND x.route = '/communication/templates'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'communication-logs', 'Logs', 'history', '/communication/logs', NULL, 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'communication' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'communication-logs' OR (x.deleted = FALSE AND x.route = '/communication/logs'));

-- Reports
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'booking-report', 'Booking Report', 'summarize', '/reports/bookings', 'REPORT', 1, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'booking-report' OR (x.deleted = FALSE AND x.route = '/reports/bookings'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'delivery-report', 'Delivery Report', 'local_shipping', '/reports/deliveries', 'REPORT', 2, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'delivery-report' OR (x.deleted = FALSE AND x.route = '/reports/deliveries'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'commission-report', 'Commission Report', 'payments', '/reports/commissions', 'REPORT', 3, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'commission-report' OR (x.deleted = FALSE AND x.route = '/reports/commissions'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'drs-report', 'DRS Report', 'directions_run', '/reports/drs', 'REPORT', 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'drs-report' OR (x.deleted = FALSE AND x.route = '/reports/drs'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'thc-report', 'Trip Hire Challan Report', 'outbound', '/reports/thc', 'REPORT', 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'thc-report' OR (x.deleted = FALSE AND x.route = '/reports/thc'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'user-performance-report', 'User Performance', 'leaderboard', '/reports/user-performance', 'REPORT', 6, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'user-performance-report' OR (x.deleted = FALSE AND x.route = '/reports/user-performance'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'branch-reports', 'Branch Reports', 'bar_chart', '/reports/branches', 'REPORT', 7, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'branch-reports' OR (x.deleted = FALSE AND x.route = '/reports/branches'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'finance-reports', 'Finance Reports', 'analytics', '/reports/finance', 'REPORT', 8, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'finance-reports' OR (x.deleted = FALSE AND x.route = '/reports/finance'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'vendor-audit-report', 'Vendor Audit Report', 'fact_check', '/reports/vendor-audit', 'REPORT', 9, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'vendor-audit-report' OR (x.deleted = FALSE AND x.route = '/reports/vendor-audit'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'customer-report', 'Customer Report', 'groups', '/reports/customers', 'REPORT', 10, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'customer-report' OR (x.deleted = FALSE AND x.route = '/reports/customers'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'unserviceable-report', 'Unserviceable Requests', 'location_off', '/reports/unserviceable', 'REPORT', 11, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'unserviceable-report' OR (x.deleted = FALSE AND x.route = '/reports/unserviceable'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'exception-report', 'Shipment Exceptions', 'report_problem', '/reports/exceptions', 'REPORT', 12, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'exception-report' OR (x.deleted = FALSE AND x.route = '/reports/exceptions'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'cancelled-orders-report', 'Cancelled Orders', 'cancel', '/reports/cancelled-orders', 'REPORT', 13, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'cancelled-orders-report' OR (x.deleted = FALSE AND x.route = '/reports/cancelled-orders'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'bulk-tracking-report', 'Bulk Shipment Tracking', 'checklist', '/reports/bulk-tracking', 'REPORT', 14, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'bulk-tracking-report' OR (x.deleted = FALSE AND x.route = '/reports/bulk-tracking'));
