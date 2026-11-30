package com.courier.modules.finance.application.payment;

/**
 * Razorpay's {@code payment.captured} webhook for an order a wallet does not own (a Paid booking paid through
 * Razorpay Checkout): whoever opened the order re-checks it with Razorpay (the webhook's own figures are not trusted).
 */
public record RazorpayOrderPaid(String orderId) {
}
