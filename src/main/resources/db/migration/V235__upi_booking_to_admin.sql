-- =============================================================================
-- V235 — Cash booking paid by QR/UPI into a company admin's account (owner, 2026-12-08)
--
-- shipment_payments.received_by_user_id: the company admin whose QR/UPI the customer paid into. Such a booking never
-- debits the branch wallet; the amount is outstanding on the booking user until that admin approves the handover entry
-- raised at booking (cash_handovers.kind = 'UPI_BOOKING', to_user_id = the admin, reference = the shipment number).
-- =============================================================================

ALTER TABLE shipment_payments
    ADD COLUMN received_by_user_id BINARY(16) NULL AFTER reference;
