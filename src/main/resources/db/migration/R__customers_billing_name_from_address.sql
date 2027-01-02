-- billing_name: the name a business customer is invoiced in, when it is not the customer's own. Null = the customer's name.
-- from_address: where the customer's shipments start, when that is not the billing address. Null = the billing address.
-- Repeatable, not versioned, so it applies in whatever order open branches with versioned migrations are merged.
SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.columns
                  WHERE table_schema = DATABASE() AND table_name = 'customers' AND column_name = 'billing_name');
SET @ddl := IF(@missing, 'ALTER TABLE customers ADD COLUMN billing_name VARCHAR(200) NULL', 'DO 0');
PREPARE add_column FROM @ddl;
EXECUTE add_column;
DEALLOCATE PREPARE add_column;

SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.columns
                  WHERE table_schema = DATABASE() AND table_name = 'customers' AND column_name = 'from_address');
SET @ddl := IF(@missing, 'ALTER TABLE customers ADD COLUMN from_address VARCHAR(500) NULL', 'DO 0');
PREPARE add_column FROM @ddl;
EXECUTE add_column;
DEALLOCATE PREPARE add_column;
