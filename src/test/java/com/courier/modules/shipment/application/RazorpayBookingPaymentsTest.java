package com.courier.modules.shipment.application;

import com.courier.modules.shipment.application.RazorpayBookingPayments.GatewayStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class RazorpayBookingPaymentsTest {

    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");

    @Test
    void razorpayStatusFollowsWhatWasOpenedAtRazorpay() {
        assertThat(RazorpayBookingPayments.gatewayStatus("PAID", "order_1", null, null, NOW)).isEqualTo(GatewayStatus.PAID);
        assertThat(RazorpayBookingPayments.gatewayStatus("PENDING", null, "qr_1", NOW.plusSeconds(60), NOW)).isEqualTo(GatewayStatus.QR_OPEN);
        assertThat(RazorpayBookingPayments.gatewayStatus("PENDING", null, "qr_1", NOW.minusSeconds(60), NOW)).isEqualTo(GatewayStatus.QR_EXPIRED);
        assertThat(RazorpayBookingPayments.gatewayStatus("PENDING", "order_1", null, null, NOW)).isEqualTo(GatewayStatus.CHECKOUT_OPENED);
        assertThat(RazorpayBookingPayments.gatewayStatus("PENDING", null, null, null, NOW)).isEqualTo(GatewayStatus.NOT_STARTED);
    }

    @Test
    void onlyListedColumnsFilter() {
        var svc = new RazorpayBookingPayments(null, null);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.values(
                        new RazorpayBookingPayments.Filter(null, null, null, null, null), "senderContact", ""))
                .isInstanceOf(com.courier.shared.exception.BusinessRuleException.class)
                .hasMessageContaining("senderContact");
        assertThat(RazorpayBookingPayments.COLUMNS).containsKeys("bookingDate", "shipmentNumber", "gatewayStatus", "paymentStatus",
                "status", "paidAt", "amount");
    }
}
