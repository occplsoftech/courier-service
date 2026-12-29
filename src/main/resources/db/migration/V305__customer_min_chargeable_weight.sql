-- =============================================================================
-- V305 — Minimum chargeable weight per business customer and service type
--
-- customer_booking_settings.min_chargeable_weight: a parcel of this customer on this service type (row without a service
-- type = All Modes) is charged on at least this many kg. NULL = not set here (the All Modes row's applies, else none);
-- 0 on a service type = no minimum there although All Modes has one. Documents keep their grams.
-- shipments.min_weight_applied: the minimum that raised a booking's chargeable weight; NULL when none did. It lets
-- "Recalculate charges" start again from the parcel's own weight after the minimum is lowered or removed.
-- =============================================================================

ALTER TABLE customer_booking_settings
    ADD COLUMN min_chargeable_weight DECIMAL(12, 3) NULL AFTER cft_air,
    ADD CONSTRAINT ck_cbs_min_weight CHECK (min_chargeable_weight IS NULL OR min_chargeable_weight >= 0);

ALTER TABLE shipments
    ADD COLUMN min_weight_applied DECIMAL(12, 3) NULL;
