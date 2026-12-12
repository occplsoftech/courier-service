package com.courier.modules.vendorbilling.costing;

import com.courier.modules.vendorbilling.domain.CollectionComponent;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CollectionSharesTest {

    private static BigDecimal d(String v) {
        return v == null ? null : new BigDecimal(v);
    }

    @Test
    void theSpecExampleSharesHalfTheToPayChargeAndDocket() {
        var collected = CollectionShares.collected(new CollectionShares.Booked(false, null, d("1000"), d("100"), d("100"), null));
        assertThat(collected.keySet()).containsExactly(CollectionComponent.TOPAY_FREIGHT, CollectionComponent.TOPAY_CHARGE,
                CollectionComponent.DOCKET);
        assertThat(collected.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("1200");

        var shares = CollectionShares.shares(collected,
                Map.of(CollectionComponent.TOPAY_CHARGE, d("50"), CollectionComponent.DOCKET, d("50")));
        assertThat(shares).hasSize(3);
        assertThat(shares.stream().map(CollectionShares.Share::share).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("100");
        assertThat(shares.get(0).share()).isEqualByComparingTo("0");
        assertThat(shares.get(0).pct()).isEqualByComparingTo("0");
    }

    @Test
    void portalCodCollectsTheCodAmountAndFeeOnly() {
        var collected = CollectionShares.collected(new CollectionShares.Booked(true, d("2500"), d("300"), d("50"), d("100"), d("40")));
        assertThat(collected).containsOnlyKeys(CollectionComponent.COD, CollectionComponent.COD_FEE);
        assertThat(collected.get(CollectionComponent.COD)).isEqualByComparingTo("2500");
    }

    @Test
    void counterCodWithoutACodAmountCollectsTheCharges() {
        var collected = CollectionShares.collected(new CollectionShares.Booked(true, BigDecimal.ZERO, d("300"), null, d("0"), d("40")));
        assertThat(collected).containsOnlyKeys(CollectionComponent.TOPAY_FREIGHT, CollectionComponent.COD_FEE);
    }

    @Test
    void sharesRoundHalfUpToPaise() {
        var shares = CollectionShares.shares(Map.of(CollectionComponent.COD_FEE, d("33.33")), Map.of(CollectionComponent.COD_FEE, d("12.5")));
        assertThat(shares.get(0).share()).isEqualByComparingTo("4.17");
    }
}
