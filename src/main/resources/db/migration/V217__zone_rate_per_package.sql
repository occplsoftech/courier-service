-- =============================================================================
-- V217 — Per-package freight on a business customer's zone rate card
--
-- rate_per_package: when set (> 0), the card prices freight as number of packages x
-- this rate (e.g. 3 x 125 = 375) instead of by weight slabs; the card's minimum freight
-- still applies. NULL keeps the existing weight-slab pricing, so every existing card is
-- unchanged.
-- =============================================================================

ALTER TABLE customer_zone_rates
    ADD COLUMN rate_per_package DECIMAL(12, 2) NULL;
