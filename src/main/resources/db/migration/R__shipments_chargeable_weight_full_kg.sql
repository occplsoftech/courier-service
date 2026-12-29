-- Bookings made before 2026-12-28 kept a parcel's chargeable weight in decimals (2.3 kg); new ones are saved at the next full kg (3 kg).
-- Every old booking is now rounded up the same way, so the MIS and other reports read alike (owner, 2026-12-29). Documents keep their
-- grams, by the package type's own mark as in ChargeableWeightCalculator. Only the weight changes: the price, invoices and payments of
-- a saved booking stay as they are. The weight before can still be read as the higher of actual_weight and volumetric_weight.
-- Safe to run again: a rounded row no longer matches.
-- Repeatable, not versioned, so it applies in whatever order open branches with versioned migrations are merged.
UPDATE shipments s
  LEFT JOIN master_package_types pt ON pt.id = s.package_type_id
   SET s.chargeable_weight = CEILING(s.chargeable_weight)
 WHERE s.chargeable_weight > 0
   AND s.chargeable_weight <> CEILING(s.chargeable_weight)
   AND NOT (CASE WHEN s.package_type_id IS NULL THEN s.shipment_type = 'DOCUMENT' ELSE COALESCE(pt.is_document, FALSE) END);
