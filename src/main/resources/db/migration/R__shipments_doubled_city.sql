-- A destination whose area and city share a name was saved twice, "Chiplun, Chiplun": keep it once. "Bibvewadi, Pune City" stays.
-- New bookings no longer save it doubled. Safe to run again: a corrected row no longer matches.
-- Repeatable, not versioned, so it applies in whatever order open branches with versioned migrations are merged.
UPDATE shipments
   SET to_city = TRIM(SUBSTRING_INDEX(to_city, ',', -1))
 WHERE to_city LIKE '%,%'
   AND LENGTH(to_city) - LENGTH(REPLACE(to_city, ',', '')) = 1
   AND TRIM(SUBSTRING_INDEX(to_city, ',', 1)) <> ''
   AND LOWER(TRIM(SUBSTRING_INDEX(to_city, ',', 1))) = LOWER(TRIM(SUBSTRING_INDEX(to_city, ',', -1)));
