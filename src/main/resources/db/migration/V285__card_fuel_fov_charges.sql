-- =============================================================================
-- V285 — Customer tax invoice: a zone rate card's fuel surcharge and FOV in their own columns
--
-- IS011: a staff booking priced from the customer's zone rate card carries the card's docket, mathadi, packing,
-- fuel surcharge and FOV inside other_charges (the booking's net amount, GST and commission rest on that).
-- V280 kept docket / mathadi / packing apart; these keep the card's fuel and FOV apart too, so the invoice prints
-- them under Fuel Surcharge and FOV instead of Other. other_charges and every total stay exactly as they are.
-- Older bookings keep NULL here (their card fuel / FOV stays under Other).
-- =============================================================================

ALTER TABLE shipment_charges
    ADD COLUMN card_fuel_charge DECIMAL(19, 4) NULL,
    ADD COLUMN card_fov_charge  DECIMAL(19, 4) NULL;
