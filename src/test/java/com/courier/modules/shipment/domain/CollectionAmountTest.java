package com.courier.modules.shipment.domain;

import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CollectionAmountTest {

    private static final String RECEIVER = "9876543210";

    @Test
    void nothingToCollectAndUpToTwoLakhPass() {
        assertThatCode(() -> CollectionAmount.requireReasonable(null, RECEIVER)).doesNotThrowAnyException();
        assertThatCode(() -> CollectionAmount.requireReasonable(new BigDecimal("200000.00"), RECEIVER)).doesNotThrowAnyException();
    }

    @Test
    void aboveTwoLakhIsRefused() {
        assertThatThrownBy(() -> CollectionAmount.requireReasonable(new BigDecimal("200000.01"), RECEIVER, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("2,00,000");
    }

    /** The booking boxes keep nine digits, so a mobile number arrives cut short. */
    @ParameterizedTest
    @ValueSource(strings = {"9876543210", "987654321", "987654"})
    void aMobileNumberIsNamedAsTheSlip(String typed) {
        assertThatThrownBy(() -> CollectionAmount.requireReasonable(new BigDecimal(typed), null, "+91 98765 43210"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("mobile number");
    }

    @Test
    void aSmallAmountThatHappensToStartTheMobilePasses() {
        assertThatCode(() -> CollectionAmount.requireReasonable(new BigDecimal("98765"), RECEIVER)).doesNotThrowAnyException();
    }
}
