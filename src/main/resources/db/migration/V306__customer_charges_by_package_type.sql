-- =============================================================================
-- V306 — Customer charges per package type as well as service type
--
-- package_type_id on a business customer's own charges and automatic settings: for one package type (Document, Non
-- Document...). NULL = every package type, which is what every existing row is, so no price changes with this migration.
-- A booking takes each value from the most specific row that has it: its service type and package type; its service type;
-- its package type (All Modes); the customer's All Modes row; then the company's own charge / the system's rule.
-- =============================================================================

ALTER TABLE booking_charge_rates
    ADD COLUMN package_type_id BINARY(16) NULL AFTER service_type_id,
    ADD CONSTRAINT ck_booking_charge_package_type CHECK (package_type_id IS NULL OR customer_id IS NOT NULL);

ALTER TABLE customer_booking_settings
    ADD COLUMN package_type_id BINARY(16) NULL AFTER service_type_id;
