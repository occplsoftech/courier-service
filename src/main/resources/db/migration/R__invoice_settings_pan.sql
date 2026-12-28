-- The company PAN printed on proformas and tax invoices, set in Invoice settings (null = the company profile's).
-- Repeatable and guarded, so it does not depend on the order numbered migrations are merged in.
SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.columns WHERE table_schema = DATABASE()
                AND table_name = 'customer_invoice_settings' AND column_name = 'pan_number');
SET @ddl := IF(@missing, 'ALTER TABLE customer_invoice_settings ADD COLUMN pan_number VARCHAR(10) NULL', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
