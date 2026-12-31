-- e-Invoice details typed on the proforma and printed on it and on the tax invoice: IRN, acknowledgement no. and date.
-- Repeatable and guarded, so it does not depend on the order numbered migrations are merged in.
SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.columns WHERE table_schema = DATABASE()
                AND table_name = 'customer_invoices' AND column_name = 'irn');
SET @ddl := IF(@missing, 'ALTER TABLE customer_invoices ADD COLUMN irn VARCHAR(64) NULL, ADD COLUMN ack_no VARCHAR(30) NULL, ADD COLUMN ack_date DATE NULL', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- The signed QR text that comes with the IRN; the invoice prints it as the e-invoice QR code.
SET @missing := (SELECT COUNT(*) = 0 FROM information_schema.columns WHERE table_schema = DATABASE()
                AND table_name = 'customer_invoices' AND column_name = 'signed_qr');
SET @ddl := IF(@missing, 'ALTER TABLE customer_invoices ADD COLUMN signed_qr TEXT NULL', 'DO 0');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
