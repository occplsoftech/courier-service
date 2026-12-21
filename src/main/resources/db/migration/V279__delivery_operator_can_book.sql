-- V279 - A delivery operator may book a parcel on the round (a cash booking, or a credit client's parcel from the
-- mobile app), so the built-in DELIVERY_OPERATOR role now holds SHIPMENT_CREATE. Companies created from now on get it
-- from DefaultRoleCatalog; this grants it to every existing company's role.
--
-- A built-in role is let through a booking check only by SHIPMENT_CREATE (the per-menu OPS_BOOKING_CREATE tick opens
-- only for roles a company created), so ticking Shipment Booking on the Roles screen cannot grant this.
-- A deliberately removed grant (soft-deleted row) is left alone: the NOT EXISTS guard does not look at `deleted`.
-- Idempotent.

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'SHIPMENT_CREATE' AND p.deleted = 0
WHERE r.role_code = 'DELIVERY_OPERATOR' AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);
