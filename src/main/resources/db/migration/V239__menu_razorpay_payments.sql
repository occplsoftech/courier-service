-- =============================================================================
-- V239 — Menu tree: MIS > Razorpay Payments (/mis/razorpay), the bookings paid or pending on Razorpay with their
-- Razorpay status. Mirrors courier-web navigation.config.ts, node id as code, as V230. Idempotent.
-- =============================================================================

SET @now = UTC_TIMESTAMP(6);

INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'mis-razorpay', 'Razorpay Payments', 'qr_code_2', '/mis/razorpay', NULL, 4, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'mis' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'mis-razorpay' OR (x.deleted = FALSE AND x.route = '/mis/razorpay'));
