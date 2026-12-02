-- V213 - DELIVERY_TRACKING_READ: the live map and day routes of delivery people.
--
-- New permission (DefaultPermissionCatalog: module DELIVERY_TRACKING, action READ), granted to every
-- existing company's COMPANY_ADMIN and BRANCH_MANAGER roles. Permission row shape follows V138, grant shape
-- follows V138 / V207. Companies created from now on get the grants from DefaultRoleCatalog.

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'DELIVERY_TRACKING_READ', 'View Delivery Tracking', 'DELIVERY_TRACKING',
       'delivery-tracking', 'READ', 1750, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'DELIVERY_TRACKING_READ');

-- A deliberately removed grant (soft-deleted row) is left alone: NOT EXISTS does not look at `deleted`.
INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'DELIVERY_TRACKING_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);
