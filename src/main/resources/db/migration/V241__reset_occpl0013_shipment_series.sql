-- =============================================================================
-- V241 — Restart customer OCCPL0013's own shipment-number series at 1
--
-- The series is now the customer code followed by a plain running number (OCCPL00131,
-- OCCPL00132, ...), no longer code + 4 digits (OCCPL00130001). The owner asked for OCCPL0013's
-- series to start again at OCCPL00131 (2026-12-08).
--
-- Removing the customer's counter row makes the next bulk-booked shipment take 1: the counter is
-- handed out by CustomerShipmentSequenceRepository.advance, an INSERT ... ON DUPLICATE KEY UPDATE
-- that starts a missing row at 1. Numbers already issued (OCCPL00130001 ...) keep their number and
-- cannot collide with the new ones (no new number has a 0 straight after the code); a number in
-- use is skipped anyway (ShipmentServiceImpl.nextCustomerShipmentNumber).
--
-- Customer codes are unique per company only: every company's customer with this code is reset.
-- =============================================================================

DELETE s FROM customer_shipment_sequences s
JOIN customers c ON c.id = s.customer_id
WHERE c.customer_code = 'OCCPL0013';
