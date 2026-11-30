package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.application.ShipmentPaymentService.CheckoutOrder;

/**
 * What the browser needs to open Razorpay Checkout for a shipment (the same popup as a wallet recharge). Already
 * paid: {@code orderId} is null and {@code payment.status} is PAID.
 */
public record ShipmentCheckoutResponse(String orderId, long amountMinor, String currency, String publicKey,
                                       String shipmentNumber, ShipmentPaymentResponse payment) {

    public static ShipmentCheckoutResponse of(CheckoutOrder o) {
        return new ShipmentCheckoutResponse(o.orderId(), o.amountMinor(), o.currency(), o.publicKey(),
                o.shipmentNumber(), ShipmentPaymentResponse.of(o.payment()));
    }
}
