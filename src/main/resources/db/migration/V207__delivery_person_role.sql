-- V207 - DELIVERY_PERSON system role.
--
-- A courier who logs in to the mobile app. Kept in step with DefaultRoleCatalog.
-- Companies created from now on get it from the catalogue; this backfills every
-- existing company. Role-insert shape follows V5, grant shape follows V138.

INSERT INTO company_roles (id, company_id, role_code, role_name, description,
                           role_type, system_role, is_default, status,
                           created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')),
       c.company_id,
       'DELIVERY_PERSON',
       'Delivery Person',
       'A courier on the road: sees assigned deliveries and closes them with proof of delivery from the mobile app.',
       'OPERATIONS',
       TRUE,
       FALSE,
       'ACTIVE',
       UTC_TIMESTAMP(6),
       UTC_TIMESTAMP(6),
       FALSE,
       0
FROM companies c
WHERE NOT EXISTS (SELECT 1
                  FROM company_roles r
                  WHERE r.company_id = c.company_id
                    AND r.role_code = 'DELIVERY_PERSON');

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code IN
     ('COMPANY_READ', 'BRANCH_READ', 'MENU_READ', 'SHIPMENT_READ', 'MANIFEST_READ',
      'DELIVERY_READ', 'DELIVERY_DELIVER', 'DELIVERY_UPLOAD', 'TRACKING_CREATE', 'DASHBOARD_READ')
   AND p.deleted = 0
WHERE r.role_code = 'DELIVERY_PERSON' AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);
