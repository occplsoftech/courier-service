package com.courier.modules.pricing.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class ChargeableWeightCalculatorTest {

    @Test
    @DisplayName("actual weight wins when heavier than volumetric")
    void actualWeightWinsWhenHeavier() {
        BigDecimal result = ChargeableWeightCalculator.calculate(
                new BigDecimal("5.000"), new BigDecimal("1.200"));

        assertThat(result).isEqualByComparingTo("5.000");
    }

    @Test
    @DisplayName("volumetric weight wins when the parcel is bulky but light")
    void volumetricWeightWinsWhenBulkier() {
        BigDecimal result = ChargeableWeightCalculator.calculate(
                new BigDecimal("1.000"), new BigDecimal("4.500"));

        assertThat(result).isEqualByComparingTo("4.500");
    }

    @Test
    @DisplayName("before the round-off: that parcel is charged on its own weight, any other weight as usual, and only inside the call")
    void beforeRoundOff() {
        BigDecimal own = new BigDecimal("2.3");
        assertThat(ChargeableWeightCalculator.beforeRoundOff(own, () -> ChargeableWeightCalculator.charged(new BigDecimal("3"), false)))
                .isEqualByComparingTo("2.3");
        assertThat(ChargeableWeightCalculator.beforeRoundOff(own, () -> ChargeableWeightCalculator.charged(own, false))).isEqualByComparingTo("2.3");
        assertThat(ChargeableWeightCalculator.beforeRoundOff(own, () -> ChargeableWeightCalculator.charged(new BigDecimal("20"), false)))
                .isEqualByComparingTo("20");
        assertThat(ChargeableWeightCalculator.charged(own, false)).isEqualByComparingTo("3");
    }

    @Test
    @DisplayName("equal weights: either is chargeable")
    void equalWeights() {
        BigDecimal result = ChargeableWeightCalculator.calculate(
                new BigDecimal("3.000"), new BigDecimal("3.000"));

        assertThat(result).isEqualByComparingTo("3.000");
    }

    @Test
    @DisplayName("a document: no company minimum, charged on its own grams")
    void noCompanyMinimum() {
        BigDecimal result = ChargeableWeightCalculator.calculate(
                new BigDecimal("0.500"), new BigDecimal("0.200"), true);

        assertThat(result).isEqualByComparingTo("0.500");
    }

    @Test
    @DisplayName("a parcel rounds up to the next full kg; a full kg stays")
    void roundsUp() {
        assertThat(ChargeableWeightCalculator.calculate(new BigDecimal("1"), new BigDecimal("4.5"), false)).isEqualByComparingTo("5");
        assertThat(ChargeableWeightCalculator.roundUp(new BigDecimal("0.001"))).isEqualByComparingTo("1");
        assertThat(ChargeableWeightCalculator.roundUp(new BigDecimal("2.000"))).isEqualByComparingTo("2");
        assertThat(ChargeableWeightCalculator.roundUp(new BigDecimal("2.001"))).isEqualByComparingTo("3");
        assertThat(ChargeableWeightCalculator.roundUp(BigDecimal.ZERO)).isEqualByComparingTo("0");
        assertThat(ChargeableWeightCalculator.roundUp(null)).isNull();
    }

    @Test
    void aCustomersMinimumRaisesOnlyALighterParcel() {
        java.math.BigDecimal ten = new java.math.BigDecimal("10");
        assertThat(ChargeableWeightCalculator.atLeast(new java.math.BigDecimal("3"), ten, false)).isEqualByComparingTo("10");
        assertThat(ChargeableWeightCalculator.atLeast(new java.math.BigDecimal("12"), ten, false)).isEqualByComparingTo("12");
        assertThat(ChargeableWeightCalculator.atLeast(new java.math.BigDecimal("3"), new java.math.BigDecimal("7.5"), false)).isEqualByComparingTo("8");
        assertThat(ChargeableWeightCalculator.atLeast(new java.math.BigDecimal("0.25"), ten, true)).isEqualByComparingTo("0.25");
        assertThat(ChargeableWeightCalculator.atLeast(new java.math.BigDecimal("3"), null, false)).isEqualByComparingTo("3");
    }
}
