-- =============================================================================
-- V290: vehicles.verified
--
-- Dispatch staff may type the number of a vehicle that is not in the fleet yet; it
-- is saved with verified = FALSE until a manager checks it. Vehicles already in the
-- fleet were entered by a manager, so they start verified.
-- =============================================================================

ALTER TABLE vehicles
    ADD COLUMN verified BOOLEAN NOT NULL DEFAULT TRUE;
