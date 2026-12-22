-- V286 - An in-scanned parcel that was put on an onward manifest and then taken off it stayed READY_FOR_MANIFEST, still
-- bound for that manifest's destination, so its branch could not put it on a DRS (717837, 2026-12-22). The removal now
-- restores IN_SCAN at the branch; this repairs the parcels already stuck.
--
-- Stuck = READY_FOR_MANIFEST, on no manifest, not a return, its latest history line is a removal from a manifest, and it
-- was in-scanned at the branch it is at now with no dispatch since. Idempotent.

CREATE TEMPORARY TABLE v286_stuck AS
SELECT s.id, s.company_id
FROM shipments s
JOIN (SELECT h.shipment_id, h.status, h.previous_status,
             ROW_NUMBER() OVER (PARTITION BY h.shipment_id ORDER BY h.changed_at DESC, h.created_at DESC) AS rn
      FROM shipment_status_history h
      JOIN shipments x ON x.id = h.shipment_id AND x.status = 'READY_FOR_MANIFEST' AND x.deleted = 0
      WHERE h.deleted = 0) last_line ON last_line.shipment_id = s.id AND last_line.rn = 1
WHERE s.status = 'READY_FOR_MANIFEST' AND s.manifest_id IS NULL AND s.rto = 0 AND s.deleted = 0
  AND s.current_location_id IS NOT NULL
  AND last_line.status = 'READY_FOR_MANIFEST' AND last_line.previous_status = 'MANIFEST_CREATED'
  AND EXISTS (SELECT 1 FROM shipment_status_history i
              WHERE i.shipment_id = s.id AND i.deleted = 0 AND i.status = 'IN_SCAN'
                AND i.branch_id = s.current_location_id
                AND NOT EXISTS (SELECT 1 FROM shipment_status_history d
                                WHERE d.shipment_id = s.id AND d.deleted = 0 AND d.status = 'DISPATCHED'
                                  AND d.changed_at > i.changed_at));

INSERT INTO shipment_status_history
    (id, company_id, shipment_id, status, previous_status, remarks, changed_at, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), t.company_id, t.id, 'IN_SCAN', 'READY_FOR_MANIFEST',
       'Back at this branch for delivery (removed from manifest)', NOW(6), NOW(6), NOW(6), 0, 0
FROM v286_stuck t;

UPDATE shipments s
JOIN v286_stuck t ON t.id = s.id
SET s.status = 'IN_SCAN', s.delivery_branch_id = s.current_location_id, s.next_location_id = NULL,
    s.updated_at = NOW(6), s.version = s.version + 1;

DROP TEMPORARY TABLE v286_stuck;
