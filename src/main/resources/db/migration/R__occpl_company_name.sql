-- OCCPL's name is "OCCPL Logistics Pvt Ltd" everywhere (owner, 2026-12-29). Company Settings had it, but the company record still said
-- "OCCPL COURIER", which sign-in, bilties, DRS, manifests, tracking and messages print. From now on a name saved in Company Settings
-- updates both. Only OCCPL; no other company is touched.
-- Repeatable, not versioned, so it applies in whatever order open branches with versioned migrations are merged. Runs once.
UPDATE companies
   SET company_name = 'OCCPL Logistics Pvt Ltd', display_name = 'OCCPL Logistics Pvt Ltd', legal_name = 'OCCPL Logistics Pvt Ltd'
 WHERE company_code IN ('OCCPL', 'OCCPL_COURIER');

UPDATE company_settings_config s
  JOIN companies c ON c.company_id = s.company_id
   SET s.company_name = 'OCCPL Logistics Pvt Ltd', s.display_name = 'OCCPL Logistics Pvt Ltd'
 WHERE c.company_code IN ('OCCPL', 'OCCPL_COURIER');
