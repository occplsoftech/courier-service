-- =============================================================================
-- V245 — Menu tree: Reports > User Performance becomes Finance > Petty Cash (/finance/petty-cash), as courier-web
-- navigation.config.ts. Same row and code (user-performance-report), so roles' menu visibility and user permissions
-- set on it carry over; its permission module stays as it was. The old route redirects in the web app.
-- =============================================================================

UPDATE menu_items m
JOIN (SELECT id FROM menu_items WHERE code = 'finance' AND deleted = FALSE LIMIT 1) f
SET m.parent_id = f.id, m.title = 'Petty Cash', m.icon = 'payments', m.route = '/finance/petty-cash', m.display_order = 6,
    m.updated_at = UTC_TIMESTAMP(6)
WHERE m.code = 'user-performance-report' AND m.deleted = FALSE;
