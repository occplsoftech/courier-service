-- MIS menu: New Account MIS and New Shipment Booking (owner, 2026-12-30), so User Permissions lists them as the other MIS pages.
-- Safe to run again: an entry already there is left alone. Repeatable, not versioned, so it applies in whatever order branches merge.
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'mis-new-account', 'New Account MIS', 'account_balance_wallet', '/mis/new-account', NULL, 5, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM menu_items p WHERE p.code = 'mis' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'mis-new-account' OR (x.deleted = FALSE AND x.route = '/mis/new-account'));
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'mis-new-booking', 'New Shipment Booking', 'assignment', '/mis/new-booking', NULL, 6, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM menu_items p WHERE p.code = 'mis' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'mis-new-booking' OR (x.deleted = FALSE AND x.route = '/mis/new-booking'));
