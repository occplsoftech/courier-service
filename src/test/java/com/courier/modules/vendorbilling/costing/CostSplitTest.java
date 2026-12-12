package com.courier.modules.vendorbilling.costing;

import com.courier.modules.vendorbilling.costing.CostSplit.BoxIn;
import com.courier.modules.vendorbilling.costing.CostSplit.BoxShare;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CostSplitTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static BigDecimal sum(List<BoxShare> s) {
        return s.stream().map(BoxShare::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void splitsByBoxWeightWithinAShipment() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        List<BoxShare> s = CostSplit.split(d("300"), Map.of("S-1", d("30")),
                List.of(new BoxIn(a, "S-1", d("8")), new BoxIn(b, "S-1", d("16"))));
        assertThat(s.get(0).billedKg()).isEqualByComparingTo("10");
        assertThat(s.get(1).billedKg()).isEqualByComparingTo("20");
        assertThat(s.get(0).amount()).isEqualByComparingTo("100");
        assertThat(s.get(1).amount()).isEqualByComparingTo("200");
    }

    @Test
    void unweighedBoxesShareEquallyAndRoundingGoesToTheHeaviest() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        List<BoxShare> s = CostSplit.split(d("100"), Map.of("S-1", d("12")),
                List.of(new BoxIn(a, "S-1", null), new BoxIn(b, "S-1", BigDecimal.ZERO), new BoxIn(c, "S-1", null)));
        assertThat(s).extracting(BoxShare::billedKg).allSatisfy(k -> assertThat(k).isEqualByComparingTo("4"));
        assertThat(sum(s)).isEqualByComparingTo("100.00");
        assertThat(s.get(0).amount()).isEqualByComparingTo("33.34");
        assertThat(s.get(1).amount()).isEqualByComparingTo("33.33");
    }

    @Test
    void aManifestLineIsSharedAcrossShipmentsByBilledKg() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        List<BoxShare> s = CostSplit.split(d("1000.01"), Map.of("S-1", d("32"), "S-2", d("25")),
                List.of(new BoxIn(a, "S-1", d("8")), new BoxIn(b, "S-1", d("8")), new BoxIn(c, "S-2", d("25"))));
        assertThat(s.get(2).billedKg()).isEqualByComparingTo("25");
        assertThat(s.get(0).billedKg()).isEqualByComparingTo("16");
        assertThat(sum(s)).isEqualByComparingTo("1000.01");
        // 25/57 of the amount; the 25 kg box is the heaviest and absorbs any rounding
        assertThat(s.get(2).amount().subtract(d("438.60")).abs()).isLessThanOrEqualTo(d("0.01"));
    }

    @Test
    void noBoxesNoShares() {
        assertThat(CostSplit.split(d("10"), Map.of(), List.of())).isEmpty();
    }
}
