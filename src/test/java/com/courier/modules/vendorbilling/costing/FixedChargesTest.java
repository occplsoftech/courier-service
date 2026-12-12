package com.courier.modules.vendorbilling.costing;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The spec's November 2026 examples (30 days). */
class FixedChargesTest {

    private static final YearMonth NOV = YearMonth.of(2026, 11);
    private static final LocalDate CARD_FROM = LocalDate.of(2026, 4, 1);

    private static FixedCharges.Window window(LocalDate coverFrom, LocalDate coverTo) {
        return FixedCharges.window(NOV, CARD_FROM, null, coverFrom, coverTo).orElseThrow();
    }

    @Test
    void perCustomerExamples() {
        FixedCharges.Charge apex = FixedCharges.perCustomer(NOV, window(LocalDate.of(2026, 1, 1), null), new BigDecimal("15000"),
                false, 14, null, null);
        assertThat(apex.total()).isEqualByComparingTo("15000");
        assertThat(apex.days()).isEqualTo(30);

        FixedCharges.Window kiranFrom16 = window(LocalDate.of(2026, 11, 16), null);
        assertThat(kiranFrom16.days()).isEqualTo(15);
        FixedCharges.Charge kiran = FixedCharges.perCustomer(NOV, kiranFrom16, new BigDecimal("8000"), true, 3, null, null);
        assertThat(kiran.total()).isEqualByComparingTo("4000");
        assertThat(kiran.working()).contains("Pro-rata: 8000 × 15 ÷ 30 days = 4000");

        FixedCharges.Charge vardhan = FixedCharges.perCustomer(NOV, window(LocalDate.of(2026, 1, 1), null), new BigDecimal("10000"),
                true, 0, null, null);
        assertThat(vardhan.total()).isEqualByComparingTo("10000");
        assertThat(vardhan.lrs()).isZero();

        FixedCharges.Charge apexCapped = FixedCharges.perCustomer(NOV, window(LocalDate.of(2026, 1, 1), null), new BigDecimal("15000"),
                false, 14, 10, new BigDecimal("120"));
        assertThat(apexCapped.overCap()).isEqualByComparingTo("480");
        assertThat(apexCapped.total()).isEqualByComparingTo("15480");
    }

    @Test
    void groupExample() {
        List<FixedCharges.Window> all = List.of(window(LocalDate.of(2026, 1, 1), null), window(LocalDate.of(2026, 1, 1), null),
                window(LocalDate.of(2026, 1, 1), null));
        FixedCharges.Charge g = FixedCharges.group(NOV, all, new BigDecimal("25000"), true, 14 + 6 + 0, 15, new BigDecimal("120"));
        assertThat(g.total()).isEqualByComparingTo("25600");
    }

    @Test
    void aGroupProRataCountsTheDaysAtLeastOneCustomerWasCovered() {
        List<FixedCharges.Window> ws = List.of(window(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 10)),
                window(LocalDate.of(2026, 11, 6), LocalDate.of(2026, 11, 15)));
        FixedCharges.Charge g = FixedCharges.group(NOV, ws, new BigDecimal("30000"), true, 0, null, null);
        assertThat(g.days()).isEqualTo(15);
        assertThat(g.total()).isEqualByComparingTo("15000");
    }

    @Test
    void windowsMeetTheCardAndTheCover() {
        assertThat(FixedCharges.window(NOV, LocalDate.of(2026, 11, 20), null, LocalDate.of(2026, 1, 1), null).orElseThrow())
                .isEqualTo(new FixedCharges.Window(LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 30)));
        assertThat(FixedCharges.window(NOV, CARD_FROM, LocalDate.of(2026, 10, 31), LocalDate.of(2026, 1, 1), null)).isEmpty();
        assertThat(FixedCharges.window(NOV, CARD_FROM, null, LocalDate.of(2026, 12, 1), null)).isEmpty();
    }

    @Test
    void aFullMonthIsChargedByTheVersionInForceAtTheEndOfTheCover() {
        assertThat(FixedCharges.fullMonthHere(NOV, LocalDate.of(2026, 11, 15), null)).isFalse();
        assertThat(FixedCharges.fullMonthHere(NOV, null, null)).isTrue();
        assertThat(FixedCharges.fullMonthHere(NOV, LocalDate.of(2026, 11, 15), LocalDate.of(2026, 11, 10))).isTrue();
    }
}
