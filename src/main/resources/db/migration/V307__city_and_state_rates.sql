-- =============================================================================
-- V307 — Zone tariff rates for one city or one state (owner, 2026-12-29).
--
-- A rate row keeps its to zone and may name a state, or a state and a city, as the old software's sheet does
-- (To zone VIDHARBHA, State MAHARASHTRA, City AMRAVATI). A delivery is priced from the narrowest rate the card has:
-- city, state, the Region's zone, the Zone. Existing rows name neither, so their prices do not change.
-- Ids point at the global geography masters: checked in the service, no foreign key (as in tariff_zone_locations).
-- =============================================================================

ALTER TABLE tariff_rate_slabs
    ADD COLUMN to_state_id BINARY(16) NULL AFTER to_zone_id,
    ADD COLUMN to_city_id  BINARY(16) NULL AFTER to_state_id,
    ADD KEY idx_trs_place (company_id, rate_card_id, to_state_id, to_city_id),
    ADD CONSTRAINT ck_trs_place CHECK (to_city_id IS NULL OR to_state_id IS NOT NULL);
