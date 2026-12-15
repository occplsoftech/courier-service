package com.courier.modules.customerbilling.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CustomerInvoiceGeneratorTest {

    @Test
    @DisplayName("a customer without a mobile matches no counter booking on the mobile")
    void blankMobileMatchesNothing() {
        assertThat(CustomerInvoiceGenerator.matchMobile(null)).isEmpty();
        assertThat(CustomerInvoiceGenerator.matchMobile("   ")).isEmpty();
        assertThat(CustomerInvoiceGenerator.matchMobile("null")).isEmpty();
        assertThat(CustomerInvoiceGenerator.matchMobile(" 9000000001 ")).isEqualTo("9000000001");
    }
}
