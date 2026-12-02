-- =============================================================================
-- V210 — Zones NORTH, SOUTH, EAST, WEST, CENTRAL and METRO become From and To zones (they were To only, V188).
--
-- Owner, 2026-12-02: a business customer's rate sheet can list several From zones and several To zones in one upload, e.g.
-- a reverse-pickup customer priced CENTRAL → PUNE ("No active from zone matches CENTRAL" was refused). The customer upload
-- now makes one card per From zone; a pickup is priced from the customer's card for the pickup pincode's Region, else for
-- its Zone (the pincode master's Zone column), as deliveries already are. These zones have no places, so a pincode still
-- resolves to its Region zone: nothing else changes.
-- =============================================================================
UPDATE tariff_zones
SET zone_usage = 'BOTH', updated_at = CURRENT_TIMESTAMP(6), version = version + 1
WHERE code IN ('NORTH', 'SOUTH', 'EAST', 'WEST', 'CENTRAL', 'METRO')
  AND zone_usage = 'TO'
  AND deleted = FALSE;
