-- The destination city of saved bookings. Invoices and reports print the part of to_city after the last comma, but a booking made
-- without picking an area saved only the pincode's post office name ("Industrial Complex Dundahera" for 122016, which is Gurgaon), and
-- some city records are a locality or taluka ("Karvir" for Kolhapur). The same rule as PincodeCityName.java: change both together.
-- Only the name changes, never a price, and a city typed or imported by hand ("GURGAON", "New Mumbai") stays. Safe to run again.
-- Repeatable, not versioned, so it applies in whatever order open branches with versioned migrations are merged.
UPDATE shipments s
  JOIN (SELECT p.code, p.name AS own_name, ci.name AS old_city,
               CASE WHEN p.code BETWEEN '122001' AND '122018' THEN 'Gurgaon'
                    WHEN p.code BETWEEN '416001' AND '416012' THEN 'Kolhapur'
                    WHEN (p.name = d.name OR p.name LIKE CONCAT(d.name, ' %')) AND LOCATE(d.name, ci.name) = 0 THEN d.name
                    ELSE ci.name END AS city
          FROM master_pincodes p
          JOIN master_areas a ON a.id = p.area_id
          JOIN master_cities ci ON ci.id = a.city_id
          JOIN master_districts d ON d.id = ci.district_id
         WHERE p.company_id = UNHEX('00000000000000000000000000000001') AND p.deleted = FALSE AND CHAR_LENGTH(p.code) = 6) g
    ON g.code = s.delivery_pincode
   SET s.to_city = CASE WHEN TRIM(SUBSTRING_INDEX(s.to_city, ',', 1)) = g.city THEN g.city
                        WHEN s.to_city LIKE '%,%'
                        THEN CONCAT(TRIM(SUBSTRING_INDEX(s.to_city, ',', 1)), ', ', g.city)
                        ELSE CONCAT(TRIM(s.to_city), ', ', g.city) END
 WHERE COALESCE(s.booked_via, '') <> 'INTERNATIONAL'
   AND ((s.to_city NOT LIKE '%,%' AND TRIM(s.to_city) IN (g.own_name, g.old_city) AND TRIM(s.to_city) <> g.city)
     OR (LENGTH(s.to_city) - LENGTH(REPLACE(s.to_city, ',', '')) = 1
         AND TRIM(SUBSTRING_INDEX(s.to_city, ',', -1)) = g.old_city AND g.old_city <> g.city))
   AND CHAR_LENGTH(s.to_city) + CHAR_LENGTH(g.city) + 2 <= 120;

-- Invoice rows keep their own copy of the city, in capitals: bring those of the bookings above in line.
UPDATE customer_invoice_lines l
  JOIN shipments s ON s.id = l.shipment_id
   SET l.destination_city = UPPER(s.to_city)
 WHERE COALESCE(s.booked_via, '') <> 'INTERNATIONAL'
   AND l.destination_pincode = s.delivery_pincode
   AND l.destination_city <> UPPER(s.to_city)
   AND TRIM(SUBSTRING_INDEX(l.destination_city, ',', 1)) = TRIM(SUBSTRING_INDEX(s.to_city, ',', 1))
   AND CHAR_LENGTH(s.to_city) <= 100;
