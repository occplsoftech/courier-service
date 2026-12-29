-- Charges Master: Reverse Pick Up Packing Charges (REVERSE_PACKING), charged like Reverse Pick Up only on reverse pickups.
-- Repeatable and guarded, so it does not depend on the order numbered migrations are merged in. A later change of this
-- check must keep REVERSE_PACKING in its list.
SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.check_constraints WHERE constraint_schema = DATABASE()
                AND constraint_name = 'ck_booking_charge_code' AND check_clause LIKE '%REVERSE_PACKING%');
SET @ddl := IF(@missing, 'ALTER TABLE booking_charge_rates DROP CHECK ck_booking_charge_code, ADD CONSTRAINT ck_booking_charge_code CHECK (charge_code IN (''HANDLING'', ''PICKUP'', ''DELIVERY'', ''AWB'', ''GREEN_TAX'', ''REVERSE_PICKUP'', ''REVERSE_PACKING'', ''COD'', ''OTHER'', ''INSURANCE'', ''APPOINTMENT'', ''TO_PAY'', ''INSTALLATION''))', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
