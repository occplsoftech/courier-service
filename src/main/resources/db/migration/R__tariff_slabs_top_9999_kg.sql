-- Zone Tariff: the last "per extra kg" slab of a lane runs to 9999 kg, not 99 kg (asked by the user on 2026-12-31).
--
-- Companies OCCPL and OCCPL_COURIER only, the company's cards and the customers' own cards. A weight above a lane's last
-- slab has no price, so everything over 99 kg was refused. Rates and steps stay as they are: up to 99 kg nothing changes.
-- A Fixed or Per Box slab ending at 99 kg is left alone: it would charge one price for any weight up to 9999 kg.
--
-- The changed slabs are listed in backup_20261231_tariff_slabs_99; to undo, set weight_to_kg = 99 for those ids.

CREATE TABLE IF NOT EXISTS backup_20261231_tariff_slabs_99 (id BINARY(16) NOT NULL PRIMARY KEY) ENGINE = InnoDB;

INSERT IGNORE INTO backup_20261231_tariff_slabs_99 (id)
SELECT s.id
FROM tariff_rate_slabs s
JOIN companies c ON c.company_id = s.company_id AND c.company_code IN ('OCCPL', 'OCCPL_COURIER') AND c.deleted = FALSE
LEFT JOIN tariff_rate_slabs h ON h.company_id = s.company_id AND h.rate_card_id = s.rate_card_id AND h.to_zone_id = s.to_zone_id
    AND h.service_type_id = s.service_type_id AND h.package_type_id = s.package_type_id AND h.deleted = FALSE
    AND h.weight_from_kg > s.weight_from_kg
WHERE s.deleted = FALSE AND s.rate_type = 'PER_EXTRA_KG' AND s.weight_to_kg = 99 AND h.id IS NULL;

UPDATE tariff_rate_slabs s
JOIN backup_20261231_tariff_slabs_99 b ON b.id = s.id
SET s.weight_to_kg = 9999, s.version = s.version + 1, s.updated_at = CURRENT_TIMESTAMP(6)
WHERE s.weight_to_kg = 99 AND s.deleted = FALSE;
