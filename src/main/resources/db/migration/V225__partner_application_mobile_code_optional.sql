-- =============================================================================
-- V225 - Join with us: the mobile code is optional
--
-- The website's franchise form no longer asks for an SMS code. An application sent without one is stored with
-- mobile_verified_at NULL (shown as "not verified" in the admin app); one sent with a correct code still records
-- when the mobile was verified.
-- =============================================================================

ALTER TABLE partner_applications MODIFY mobile_verified_at TIMESTAMP(6) NULL;
