-- A business customer's rate card can also price the way back (reverse pickup): PUNE to CENTRAL for CENTRAL to PUNE.
-- On for every customer card, those already there included; it can be switched off card by card.
-- Repeatable and guarded, so it does not depend on the order numbered migrations are merged in.
SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.columns WHERE table_schema = DATABASE()
                AND table_name = 'tariff_rate_cards' AND column_name = 'reverse_pickup');
SET @ddl := IF(@missing, 'ALTER TABLE tariff_rate_cards ADD COLUMN reverse_pickup BOOLEAN NOT NULL DEFAULT TRUE', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
