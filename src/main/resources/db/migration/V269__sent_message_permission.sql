-- V269 - SENT_MESSAGE_READ: the Sent Messages log (V268) becomes a permission, so it can be given to any role or user
-- in Assign Permissions / User Permissions instead of only to company admins.
--
-- New permission (DefaultPermissionCatalog: module SENT_MESSAGE, action READ), granted to every existing company's
-- COMPANY_ADMIN role. Permission row shape follows V213. Companies created from now on get it from DefaultRoleCatalog
-- (COMPANY_ADMIN holds every permission). Also adds the menu row, so the menu shows in the permission trees. Idempotent.

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'SENT_MESSAGE_READ', 'View Sent Messages', 'SENT_MESSAGE',
       'sent-messages', 'READ', 2720, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'SENT_MESSAGE_READ');

-- A deliberately removed grant (soft-deleted row) is left alone: NOT EXISTS does not look at `deleted`.
INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'SENT_MESSAGE_READ' AND p.deleted = 0
WHERE r.role_code = 'COMPANY_ADMIN' AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

SET @now = UTC_TIMESTAMP(6);

INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'communication-sent', 'Sent Messages', 'outgoing_mail', '/communication/sent-messages', 'SENT_MESSAGE', 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'communication' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'communication-sent' OR (x.deleted = FALSE AND x.route = '/communication/sent-messages'));
