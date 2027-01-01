-- =============================================================================
-- V308 — Zone tariff rates for one district (owner, 2026-12-31).
--
-- Between the city's and the state's rate of V307: a delivery is priced from the narrowest rate the card has, city, district,
-- state, the Region's zone, the Zone. A district's row names its state too and no city. Existing rows are not changed.
-- The id points at the global geography master: checked in the service, no foreign key (as to_state_id and to_city_id).
-- =============================================================================

ALTER TABLE tariff_rate_slabs
    ADD COLUMN to_district_id BINARY(16) NULL AFTER to_state_id,
    ADD KEY idx_trs_district (company_id, rate_card_id, to_district_id),
    ADD CONSTRAINT ck_trs_district CHECK (to_district_id IS NULL OR (to_state_id IS NOT NULL AND to_city_id IS NULL));
