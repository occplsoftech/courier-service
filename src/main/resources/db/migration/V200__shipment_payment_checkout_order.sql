-- =============================================================================
-- V200 — A Paid booking's Razorpay payment can be taken through Razorpay Checkout (the same popup as a wallet
-- recharge: UPI QR, UPI apps, cards, netbanking) instead of a Razorpay QR code. Checkout runs on Razorpay Orders,
-- which every Razorpay account has; QR Codes is a separate product Razorpay must enable on the account.
--
-- shipment_payments.gateway_order_id: the Razorpay order opened for the shipment's final amount. One per payment,
-- reused while it is unpaid so a customer who paid an earlier attempt is still found.
-- =============================================================================

ALTER TABLE shipment_payments
    ADD COLUMN gateway_order_id VARCHAR(64) NULL AFTER reference,
    ADD INDEX idx_shipment_payments_order (gateway_order_id);
