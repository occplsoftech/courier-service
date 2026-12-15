-- V271 - Operations menu permissions: one permission module per Operations sidebar menu (OPS_*), so a company-created
-- role can be given one menu at a time from Assign Permissions.
--
-- 1. The 35 OPS_* permissions (DefaultPermissionCatalog; name and display_order as Permission.applyInvariants derives
--    them, resource = the menu id). Row shape follows V213 / V269.
-- 2. Grants to every existing company's built-in roles, mirroring MenuPermissionSeeds.ALL code by code: a listed role
--    gets the code only if it already holds the legacy permission in a live (deleted = 0) role_permissions row, so no
--    built-in role gains a menu it could not already reach. COMPANY_ADMIN gets every code with no legacy condition.
--    A deliberately removed grant (soft-deleted row) is left alone: the NOT EXISTS guard does not look at `deleted`.
--    Companies created from now on get the same from DefaultRoleCatalog.
-- 3. The Weigh Boxes menu row (missing from V203), then every Operations menu row names its OPS_* module.
--
-- OperationsMenuPermissionsMigrationTest parses this file against MenuPermissionSeeds / DefaultPermissionCatalog:
-- keep one statement per code and this exact formatting. Idempotent.

-- 1. Permissions

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_BOOKING_READ', 'Read Shipment Booking', 'OPS_BOOKING',
       'booking', 'READ', 302, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_BOOKING_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_BOOKING_CREATE', 'Create Shipment Booking', 'OPS_BOOKING',
       'booking', 'CREATE', 301, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_BOOKING_CREATE');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_BUSINESS_BOOKING_READ', 'Read Business Booking', 'OPS_BUSINESS_BOOKING',
       'business-booking', 'READ', 303, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_BUSINESS_BOOKING_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_BUSINESS_BOOKING_CREATE', 'Create Business Booking', 'OPS_BUSINESS_BOOKING',
       'business-booking', 'CREATE', 302, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_BUSINESS_BOOKING_CREATE');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_SHIPMENT_SEARCH_READ', 'Read Shipment Search', 'OPS_SHIPMENT_SEARCH',
       'shipment-search', 'READ', 304, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_SHIPMENT_SEARCH_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_SHIPMENT_SEARCH_UPDATE', 'Update Shipment Search', 'OPS_SHIPMENT_SEARCH',
       'shipment-search', 'UPDATE', 305, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_SHIPMENT_SEARCH_UPDATE');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_SHIPMENT_SEARCH_CANCEL', 'Cancel Shipment Search', 'OPS_SHIPMENT_SEARCH',
       'shipment-search', 'CANCEL', 326, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_SHIPMENT_SEARCH_CANCEL');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_SHIPMENT_SEARCH_EXPORT', 'Export Shipment Search', 'OPS_SHIPMENT_SEARCH',
       'shipment-search', 'EXPORT', 308, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_SHIPMENT_SEARCH_EXPORT');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_TRACK_READ', 'Read Track Shipment', 'OPS_TRACK',
       'track', 'READ', 305, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_TRACK_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_LOADING_SHEET_READ', 'Read Loading Sheet', 'OPS_LOADING_SHEET',
       'manifest', 'READ', 306, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_LOADING_SHEET_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_LOADING_SHEET_CREATE', 'Create Loading Sheet', 'OPS_LOADING_SHEET',
       'manifest', 'CREATE', 305, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_LOADING_SHEET_CREATE');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_LOADING_SHEET_UPDATE', 'Update Loading Sheet', 'OPS_LOADING_SHEET',
       'manifest', 'UPDATE', 307, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_LOADING_SHEET_UPDATE');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_WEIGH_BOXES_READ', 'Read Weigh Boxes', 'OPS_WEIGH_BOXES',
       'weigh-boxes', 'READ', 307, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_WEIGH_BOXES_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_WEIGH_BOXES_UPDATE', 'Update Weigh Boxes', 'OPS_WEIGH_BOXES',
       'weigh-boxes', 'UPDATE', 308, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_WEIGH_BOXES_UPDATE');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_THC_READ', 'Read Trip Hire Challan (THC)', 'OPS_THC',
       'dispatch', 'READ', 308, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_THC_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_THC_DISPATCH', 'Dispatch Trip Hire Challan (THC)', 'OPS_THC',
       'dispatch', 'DISPATCH', 324, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_THC_DISPATCH');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_THC_UPDATE', 'Update Trip Hire Challan (THC)', 'OPS_THC',
       'dispatch', 'UPDATE', 309, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_THC_UPDATE');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_IN_SCAN_READ', 'Read In-Scan', 'OPS_IN_SCAN',
       'receive', 'READ', 309, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_IN_SCAN_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_IN_SCAN_RECEIVE', 'Receive In-Scan', 'OPS_IN_SCAN',
       'receive', 'RECEIVE', 326, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_IN_SCAN_RECEIVE');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_PENDING_DELIVERY_READ', 'Read Pending Delivery', 'OPS_PENDING_DELIVERY',
       'pending-delivery', 'READ', 310, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_PENDING_DELIVERY_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_PENDING_DELIVERY_ASSIGN', 'Assign Pending Delivery', 'OPS_PENDING_DELIVERY',
       'pending-delivery', 'ASSIGN', 321, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_PENDING_DELIVERY_ASSIGN');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_DRS_READ', 'Read Delivery Run Sheet (DRS)', 'OPS_DRS',
       'out-for-delivery', 'READ', 311, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_DRS_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_DRS_ASSIGN', 'Assign Delivery Run Sheet (DRS)', 'OPS_DRS',
       'out-for-delivery', 'ASSIGN', 322, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_DRS_ASSIGN');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_DELIVERY_READ', 'Read Delivery', 'OPS_DELIVERY',
       'delivery', 'READ', 312, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_DELIVERY_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_DELIVERY_DELIVER', 'Deliver Delivery', 'OPS_DELIVERY',
       'delivery', 'DELIVER', 330, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_DELIVERY_DELIVER');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_UNDELIVERED_READ', 'Read Undelivered', 'OPS_UNDELIVERED',
       'undelivered', 'READ', 313, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_UNDELIVERED_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_UNDELIVERED_UPDATE', 'Update Undelivered', 'OPS_UNDELIVERED',
       'undelivered', 'UPDATE', 314, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_UNDELIVERED_UPDATE');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_RETURNS_READ', 'Read Returns', 'OPS_RETURNS',
       'returns', 'READ', 314, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_RETURNS_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_RETURNS_UPDATE', 'Update Returns', 'OPS_RETURNS',
       'returns', 'UPDATE', 315, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_RETURNS_UPDATE');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_POD_REVIEW_READ', 'Read POD Review', 'OPS_POD_REVIEW',
       'pod-review', 'READ', 315, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_POD_REVIEW_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_POD_REVIEW_APPROVE', 'Approve POD Review', 'OPS_POD_REVIEW',
       'pod-review', 'APPROVE', 321, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_POD_REVIEW_APPROVE');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_POD_COMPANY_UPLOAD_READ', 'Read POD Company Upload', 'OPS_POD_COMPANY_UPLOAD',
       'pod-company-upload', 'READ', 316, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_POD_COMPANY_UPLOAD_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_POD_COMPANY_UPLOAD_UPLOAD', 'Upload POD Company Upload', 'OPS_POD_COMPANY_UPLOAD',
       'pod-company-upload', 'UPLOAD', 325, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_POD_COMPANY_UPLOAD_UPLOAD');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_POD_BULK_UPLOAD_READ', 'Read POD Bulk Upload', 'OPS_POD_BULK_UPLOAD',
       'pod-bulk-upload', 'READ', 317, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_POD_BULK_UPLOAD_READ');

INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'OPS_POD_BULK_UPLOAD_UPLOAD', 'Upload POD Bulk Upload', 'OPS_POD_BULK_UPLOAD',
       'pod-bulk-upload', 'UPLOAD', 326, NULL, TRUE, 'ACTIVE',
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'OPS_POD_BULK_UPLOAD_UPLOAD');

-- 2. Grants (one per MenuPermissionSeeds.Seed)

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_BOOKING_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'SHIPMENT_CREATE' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_BOOKING_CREATE' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'SHIPMENT_CREATE' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_BUSINESS_BOOKING_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'SHIPMENT_CREATE' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_BUSINESS_BOOKING_CREATE' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'SHIPMENT_CREATE' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_SHIPMENT_SEARCH_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR', 'DELIVERY_OPERATOR', 'ACCOUNTS') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'SHIPMENT_READ' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_SHIPMENT_SEARCH_UPDATE' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'SHIPMENT_UPDATE' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_SHIPMENT_SEARCH_CANCEL' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'SHIPMENT_DELETE' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_SHIPMENT_SEARCH_EXPORT' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR', 'DELIVERY_OPERATOR', 'ACCOUNTS') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'SHIPMENT_READ' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_TRACK_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR', 'DELIVERY_OPERATOR', 'ACCOUNTS') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'SHIPMENT_READ' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_LOADING_SHEET_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'TRACKING_CREATE' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_LOADING_SHEET_CREATE' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'TRACKING_CREATE' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_LOADING_SHEET_UPDATE' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'TRACKING_CREATE' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_WEIGH_BOXES_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'MANIFEST_DISPATCH' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_WEIGH_BOXES_UPDATE' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'MANIFEST_DISPATCH' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_THC_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'MANIFEST_DISPATCH' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_THC_DISPATCH' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'BOOKING_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'MANIFEST_DISPATCH' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_THC_UPDATE' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'MANIFEST_DISPATCH' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_IN_SCAN_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'DELIVERY_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'MANIFEST_RECEIVE' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_IN_SCAN_RECEIVE' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'DELIVERY_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'MANIFEST_RECEIVE' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_PENDING_DELIVERY_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'DELIVERY_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'DELIVERY_ASSIGN' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_PENDING_DELIVERY_ASSIGN' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'DELIVERY_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'DELIVERY_ASSIGN' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_DRS_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'DELIVERY_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'DELIVERY_ASSIGN' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_DRS_ASSIGN' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'DELIVERY_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'DELIVERY_ASSIGN' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_DELIVERY_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'DELIVERY_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'DELIVERY_DELIVER' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_DELIVERY_DELIVER' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'DELIVERY_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'DELIVERY_DELIVER' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_UNDELIVERED_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'DELIVERY_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'DELIVERY_DELIVER' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_UNDELIVERED_UPDATE' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'DELIVERY_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'DELIVERY_DELIVER' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_RETURNS_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'DELIVERY_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'DELIVERY_DELIVER' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_RETURNS_UPDATE' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'DELIVERY_OPERATOR') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND (r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp
                                                  WHERE lp.role_id = r.id AND lp.permission_code = 'DELIVERY_DELIVER' AND lp.deleted = 0))
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_POD_REVIEW_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_POD_REVIEW_APPROVE' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_POD_COMPANY_UPLOAD_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_POD_COMPANY_UPLOAD_UPLOAD' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_POD_BULK_UPLOAD_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'OPS_POD_BULK_UPLOAD_UPLOAD' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

-- 3. Menu rows
SET @now = UTC_TIMESTAMP(6);

INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'weigh-boxes', 'Weigh Boxes', 'scale', '/movement/weigh-boxes', 'OPS_WEIGH_BOXES', 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'operations' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'weigh-boxes' OR (x.deleted = FALSE AND x.route = '/movement/weigh-boxes'));


UPDATE menu_items SET permission_module = 'OPS_BOOKING', updated_at = @now WHERE code = 'booking' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_BUSINESS_BOOKING', updated_at = @now WHERE code = 'business-booking' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_SHIPMENT_SEARCH', updated_at = @now WHERE code = 'shipment-search' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_TRACK', updated_at = @now WHERE code = 'track' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_LOADING_SHEET', updated_at = @now WHERE code = 'manifest' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_WEIGH_BOXES', updated_at = @now WHERE code = 'weigh-boxes' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_THC', updated_at = @now WHERE code = 'dispatch' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_IN_SCAN', updated_at = @now WHERE code = 'receive' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_PENDING_DELIVERY', updated_at = @now WHERE code = 'pending-delivery' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_DRS', updated_at = @now WHERE code = 'out-for-delivery' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_DELIVERY', updated_at = @now WHERE code = 'delivery' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_UNDELIVERED', updated_at = @now WHERE code = 'undelivered' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_RETURNS', updated_at = @now WHERE code = 'returns' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_POD_REVIEW', updated_at = @now WHERE code = 'pod-review' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_POD_COMPANY_UPLOAD', updated_at = @now WHERE code = 'pod-company-upload' AND deleted = FALSE;

UPDATE menu_items SET permission_module = 'OPS_POD_BULK_UPLOAD', updated_at = @now WHERE code = 'pod-bulk-upload' AND deleted = FALSE;
