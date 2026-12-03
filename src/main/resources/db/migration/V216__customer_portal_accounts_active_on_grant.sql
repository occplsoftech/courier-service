-- =============================================================================
-- V216 — Customer portal accounts are active as soon as access is granted
--
-- Granting portal access now creates an ACTIVE account: the customer signs in with
-- the temporary password and can use the portal at once, with no activation e-mail.
-- Accounts granted earlier and still waiting for their activation link (PENDING)
-- would sign in and be refused ("no access to the customer portal"): they are
-- activated here. Staff accounts and disabled portal accounts are not touched.
-- =============================================================================

UPDATE users u
SET u.status = 'ACTIVE'
WHERE u.status = 'PENDING'
  AND u.customer_id IS NOT NULL
  AND EXISTS (SELECT 1 FROM user_roles r WHERE r.user_id = u.id AND r.role = 'CUSTOMER');
