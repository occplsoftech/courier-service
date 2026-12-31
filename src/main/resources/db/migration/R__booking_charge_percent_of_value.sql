
-- Charges Master: Insurance as a % of the shipment value (PERCENT_OF_VALUE). charge_value % of the value up to value_limit,
-- percent_above % on the part above it, at least min_amount. Separate from FOV: a customer can have either or both.
-- No existing charge changes. Repeatable and guarded, so it does not depend on the order numbered migrations are merged in.
SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.columns WHERE table_schema = DATABASE()
                AND table_name = 'booking_charge_rates' AND column_name = 'value_limit');
SET @ddl := IF(@missing, 'ALTER TABLE booking_charge_rates ADD COLUMN value_limit DECIMAL(14, 2) NULL AFTER min_amount, ADD COLUMN percent_above DECIMAL(12, 3) NULL AFTER value_limit, DROP CHECK ck_booking_charge_calc, ADD CONSTRAINT ck_booking_charge_calc CHECK (calc_method IN (''FIXED'', ''PER_KG'', ''PER_PIECE'', ''PERCENT_OF_FREIGHT'', ''PERCENT_OF_COD'', ''PERCENT_OF_VALUE'')), ADD CONSTRAINT ck_booking_charge_of_value CHECK (calc_method <> ''PERCENT_OF_VALUE'' OR charge_code = ''INSURANCE''), ADD CONSTRAINT ck_booking_charge_tiers CHECK ((value_limit IS NULL AND percent_above IS NULL) OR calc_method = ''PERCENT_OF_VALUE'')', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
