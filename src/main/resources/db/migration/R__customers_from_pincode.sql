-- Where a customer's shipments start when that is not the billing address: fills From pincode when booking. Null = billing pincode.
-- Repeatable, not versioned, so it applies in whatever order open branches with versioned migrations are merged.
SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.columns
                  WHERE table_schema = DATABASE() AND table_name = 'customers' AND column_name = 'from_pincode');
SET @ddl := IF(@missing, 'ALTER TABLE customers ADD COLUMN from_pincode VARCHAR(10) NULL', 'DO 0');
PREPARE add_column FROM @ddl;
EXECUTE add_column;
DEALLOCATE PREPARE add_column;
