-- =============================================================================
-- V226 — Release shipments still linked to a deleted (or missing) manifest
--
-- Deleting a draft manifest used to release only the shipments still MANIFEST_CREATED. A shipment
-- whose status had been changed (e.g. overridden back to BOOKED) kept the link, so tracking showed
-- "Manifest not found" and DRS generation left it out as "on a manifest".
--
-- A MANIFEST_CREATED one reverts as a manual removal does: BOOKED at its booking branch, else
-- READY_FOR_MANIFEST. Every other one keeps its status and only loses the link.
-- =============================================================================

UPDATE shipments s
LEFT JOIN manifests m ON m.id = s.manifest_id
SET s.status = CASE
        WHEN s.status <> 'MANIFEST_CREATED' THEN s.status
        WHEN s.current_location_id IS NULL OR s.current_location_id = s.booking_branch_id THEN 'BOOKED'
        ELSE 'READY_FOR_MANIFEST'
    END,
    s.manifest_id = NULL
WHERE s.manifest_id IS NOT NULL
  AND (m.id IS NULL OR m.deleted = 1);
