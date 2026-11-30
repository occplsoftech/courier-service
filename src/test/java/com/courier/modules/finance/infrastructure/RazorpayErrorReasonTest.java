package com.courier.modules.finance.infrastructure;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Razorpay's own reason is shown when it refuses a request, instead of "could not be reached". */
class RazorpayErrorReasonTest {

    @Test
    @DisplayName("reads error.description from Razorpay's error body")
    void readsDescription() {
        assertThat(RazorpayPaymentGateway.razorpayReason(
                "{\"error\":{\"code\":\"BAD_REQUEST_ERROR\",\"description\":\"QR code feature is not enabled for this merchant\"}}"))
                .isEqualTo("QR code feature is not enabled for this merchant.");
        assertThat(RazorpayPaymentGateway.razorpayReason("{\"error\":{\"description\":\"close_by must be at least 2 minutes.\"}}"))
                .isEqualTo("close_by must be at least 2 minutes.");
    }

    @Test
    @DisplayName("no reason when the body is empty, not JSON or has no description")
    void noReason() {
        assertThat(RazorpayPaymentGateway.razorpayReason(null)).isNull();
        assertThat(RazorpayPaymentGateway.razorpayReason("<html>Bad gateway</html>")).isNull();
        assertThat(RazorpayPaymentGateway.razorpayReason("{\"error\":{\"code\":\"X\"}}")).isNull();
        assertThat(RazorpayPaymentGateway.razorpayReason("{\"error\":{\"description\":null}}")).isNull();
    }
}
