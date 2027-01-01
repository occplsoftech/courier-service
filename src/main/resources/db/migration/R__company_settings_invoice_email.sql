-- Company Settings -> Notification: e-mail a business customer their invoice when it is made final. Off for every company.
-- Repeatable and guarded, so it does not depend on the order numbered migrations are merged in.
SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.columns WHERE table_schema = DATABASE()
                AND table_name = 'company_settings' AND column_name = 'invoice_email_enabled');
SET @ddl := IF(@missing, 'ALTER TABLE company_settings ADD COLUMN invoice_email_enabled BOOLEAN NOT NULL DEFAULT FALSE', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
