package com.courier.modules.shipment.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** What Razorpay Checkout handed the browser after a successful payment. */
public record ShipmentCheckoutConfirmRequest(@NotBlank @Size(max = 64) String gatewayOrderId,
                                             @NotBlank @Size(max = 64) String paymentReference,
                                             @NotBlank @Size(max = 256) String signature) {
}
