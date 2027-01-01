-- Company Settings -> Notification: e-mail a business customer their invoice when it is made final. Off for every company.
-- Repeatable and guarded, so it does not depend on the order numbered migrations are merged in.
SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.columns WHERE table_schema = DATABASE()
                AND table_name = 'company_settings_config' AND column_name = 'invoice_email_enabled');
SET @ddl := IF(@missing, 'ALTER TABLE company_settings_config ADD COLUMN invoice_email_enabled BOOLEAN NOT NULL DEFAULT FALSE', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- The first version of this file (on dev for a few minutes, 2027-01-01) put the column on company_settings, which nothing reads.
SET @stray := (SELECT COUNT(*) > 0 FROM information_schema.columns WHERE table_schema = DATABASE()
              AND table_name = 'company_settings' AND column_name = 'invoice_email_enabled');
SET @ddl := IF(@stray, 'ALTER TABLE company_settings DROP COLUMN invoice_email_enabled', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
