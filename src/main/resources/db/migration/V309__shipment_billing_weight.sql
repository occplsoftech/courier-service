-- =============================================================================
-- V309 — Billing weight of a booking
--
-- A zone tariff FIXED slab prices the whole slab: 10 kg in a 0.001–20 kg slab at ₹200 is billed for 20 kg. The
-- Account MIS "Billing Wt" and the invoice WEIGHT now show 20 instead of 10, so the rate matches the weight on paper.
-- NULL = billed at the chargeable weight (every booking before this, and every Per Kg / per-box price). Set when the
-- booking is saved, edited or its charges recalculated. Amounts never depend on it.
-- =============================================================================

ALTER TABLE shipment_charges
    ADD COLUMN billing_weight DECIMAL(10, 3) NULL AFTER card_fov_charge;

-- One-time data fixes run by the application after a deploy; a row means the fix has run (BillingWeightBackfill).
CREATE TABLE IF NOT EXISTS data_fix_runs (
    name     VARCHAR(80)  NOT NULL,
    ran_at   TIMESTAMP(6) NOT NULL,
    result   VARCHAR(255) NULL,
    PRIMARY KEY (name)
);
