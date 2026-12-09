package com.courier.modules.finance.application;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class WalletAutoCreditTest {

    private static final WalletAutoCredit.Rule RULE =
            new WalletAutoCredit.Rule(true, new BigDecimal("7000"), new BigDecimal("10000"), null);

    @Test
    void creditsBackToTheTargetOnlyBelowTheFloor() {
        assertThat(WalletAutoCredit.topUp(RULE, new BigDecimal("7000"), BigDecimal.ZERO)).isEqualByComparingTo("0");
        assertThat(WalletAutoCredit.topUp(RULE, new BigDecimal("6999"), BigDecimal.ZERO)).isEqualByComparingTo("3001");
        assertThat(WalletAutoCredit.topUp(RULE, new BigDecimal("2000"), BigDecimal.ZERO)).isEqualByComparingTo("8000");
        assertThat(WalletAutoCredit.topUp(RULE, new BigDecimal("-500"), BigDecimal.ZERO)).isEqualByComparingTo("10500");
    }

    @Test
    void offOrAtTheLimitCreditsNothingMore() {
        var off = new WalletAutoCredit.Rule(false, new BigDecimal("7000"), new BigDecimal("10000"), null);
        assertThat(WalletAutoCredit.topUp(off, new BigDecimal("100"), BigDecimal.ZERO)).isEqualByComparingTo("0");
        var capped = new WalletAutoCredit.Rule(true, new BigDecimal("7000"), new BigDecimal("10000"), new BigDecimal("20000"));
        assertThat(WalletAutoCredit.topUp(capped, new BigDecimal("2000"), new BigDecimal("15000"))).isEqualByComparingTo("5000");
        assertThat(WalletAutoCredit.topUp(capped, new BigDecimal("2000"), new BigDecimal("20000"))).isEqualByComparingTo("0");
        assertThat(WalletAutoCredit.topUp(null, new BigDecimal("2000"), BigDecimal.ZERO)).isEqualByComparingTo("0");
    }

    @Test
    void aRechargePaysBackAtMostWhatIsOwedTheRechargeAndTheBalance() {
        assertThat(WalletAutoCredit.repayment(new BigDecimal("3000"), new BigDecimal("5000"), new BigDecimal("13000")))
                .isEqualByComparingTo("3000");
        assertThat(WalletAutoCredit.repayment(new BigDecimal("9000"), new BigDecimal("5000"), new BigDecimal("15000")))
                .isEqualByComparingTo("5000");
        assertThat(WalletAutoCredit.repayment(BigDecimal.ZERO, new BigDecimal("5000"), new BigDecimal("15000")))
                .isEqualByComparingTo("0");
    }
}
