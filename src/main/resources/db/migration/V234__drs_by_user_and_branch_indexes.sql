-- =============================================================================
-- V234: read one delivery person's, or one branch's, DRS rows without the rest of the company's
--
-- The app asks for a delivery person's own runs every time it is opened. That read every row the company assigned in
-- the date range and dropped the others in Java. It now filters in the query; these indexes serve it.
-- =============================================================================

ALTER TABLE delivery_assignment
    ADD INDEX idx_delivery_assignment_user_assigned (company_id, delivery_user_id, assigned_at),
    ADD INDEX idx_delivery_assignment_branch_assigned (company_id, delivery_branch_id, assigned_at);
