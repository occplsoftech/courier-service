-- Lookups by pincode alone (the delivery district of every shipment list row, cash bill, customer invoice, partner
-- coverage) had no index to use: pincodes belong to the shared master company, so uk_master_pincodes_code
-- (company_id, code) does not help, and each lookup read the whole table.
-- Repeatable, not versioned, so it applies in whatever order open branches with versioned migrations are merged.
SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.statistics
                  WHERE table_schema = DATABASE() AND table_name = 'master_pincodes' AND index_name = 'idx_master_pincodes_code');
SET @ddl := IF(@missing, 'CREATE INDEX idx_master_pincodes_code ON master_pincodes (code)', 'DO 0');
PREPARE add_index FROM @ddl;
EXECUTE add_index;
DEALLOCATE PREPARE add_index;
