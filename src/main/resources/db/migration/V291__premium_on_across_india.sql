-- =============================================================================
-- V291 — Premium is offered across India (owner, 2026-12-24).
--
-- The owner's pincode master (V185) has Premium at 259 of its 19,127 pincodes; bookings to any other were refused with
-- "Premium service does not deliver to pincode X". Premium is switched on at every pincode that is itself serviceable
-- and has at least one other service. A pincode that is off, or that no service reaches, stays as it is.
--
-- Where it is switched on, Premium takes the ODA flag and the TAT of the pincode's Air service (else Document, Surface,
-- Air Cargo, Surface Cargo), so a remote place is not promised in the service type's default days nor priced without
-- its ODA charge. A pincode that already has Premium is not touched.
--
-- pincode_master_sheet keeps the sheet's own text, so premium_service <> 'Yes' there still tells which were off.
-- =============================================================================

SET @p = UNHEX('00000000000000000000000000000001');

UPDATE master_pincodes
SET premium_oda = COALESCE(CASE
        WHEN air_serviceable THEN air_oda
        WHEN doc_serviceable THEN doc_oda
        WHEN surface_serviceable THEN surface_oda
        WHEN air_cargo_serviceable THEN air_cargo_oda
        ELSE surface_cargo_oda END, FALSE),
    premium_tat_hours = CASE
        WHEN air_serviceable THEN air_tat_hours
        WHEN doc_serviceable THEN doc_tat_hours
        WHEN surface_serviceable THEN surface_tat_hours
        WHEN air_cargo_serviceable THEN air_cargo_tat_hours
        ELSE surface_cargo_tat_hours END,
    premium_serviceable = TRUE,
    updated_at = UTC_TIMESTAMP(6),
    version = version + 1
WHERE company_id = @p
  AND deleted = FALSE
  AND serviceable = TRUE
  AND COALESCE(premium_serviceable, FALSE) = FALSE
  AND (air_serviceable OR doc_serviceable OR surface_serviceable OR air_cargo_serviceable OR surface_cargo_serviceable);
