-- Cash handover for a shipment whose payment is pending (owner, 2026-12-08): the handover names the shipment, and
-- approving it turns that shipment's counter payment from PENDING to PAID. A QR/UPI booking paid into a company
-- admin's account (V235) names its shipment the same way.
ALTER TABLE cash_handovers
    ADD COLUMN shipment_number VARCHAR(40) NULL AFTER reference,
    ADD INDEX idx_cash_handover_shipment (company_id, shipment_number);

-- Which approved handover settled a pending payment, so voiding that handover puts the payment back to PENDING.
ALTER TABLE shipment_payments
    ADD COLUMN settled_by_handover_id BINARY(16) NULL AFTER received_by_user_id;
