-- =============================================================================
-- V233 — How a shipment was booked, so that Edit opens the screen it was booked on.
--
-- shipments.booked_via: SHIPMENT_BOOKING, BUSINESS_BOOKING, MSRTC, QUICK, CASH, CREDIT (the booking screens), BULK, PORTAL,
--   PARTNER_API, OLD_SOFTWARE (made by the system). NULL on an older booking whose screen was not recorded: Edit works
--   the screen out from what was booked.
--
-- Older rows are marked only where something certain says how they were booked. The portal and the old software matter
-- most: an edit keeps the price those were booked at.
-- =============================================================================

ALTER TABLE shipments
    ADD COLUMN booked_via VARCHAR(20) NULL AFTER flow_type;

UPDATE shipments SET booked_via = 'OLD_SOFTWARE' WHERE legacy_order_id IS NOT NULL;

UPDATE shipments s JOIN portal_bookings p ON p.shipment_id = s.id
SET s.booked_via = 'PORTAL' WHERE s.booked_via IS NULL;
UPDATE shipments SET booked_via = 'PORTAL' WHERE booked_via IS NULL AND remarks LIKE 'Customer portal booking %';

UPDATE shipments s JOIN partner_orders o ON o.shipment_id = s.id
SET s.booked_via = 'PARTNER_API' WHERE s.booked_via IS NULL;

UPDATE shipments SET booked_via = 'MSRTC' WHERE booked_via IS NULL AND flow_type = 'MSRTC';
UPDATE shipments SET booked_via = 'BULK' WHERE booked_via IS NULL AND (remarks = 'Bulk booking' OR remarks LIKE '% · Bulk booking');
UPDATE shipments SET booked_via = 'QUICK' WHERE booked_via IS NULL AND remarks = 'Quick Booking';
