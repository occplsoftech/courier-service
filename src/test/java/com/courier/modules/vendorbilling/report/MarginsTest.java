package com.courier.modules.vendorbilling.report;

import com.courier.modules.vendorbilling.report.BillingReportService.ShipmentMargin;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarginsTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void aFixedChargeIsSpreadOverTheShipmentsItCoveredAndAddsUpExactly() {
        UUID apex = UUID.randomUUID();
        UUID group = UUID.randomUUID();
        UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID();
        // Apex ₹15,480 over 3 LRs (5,160 each); the group ₹100 over 3 LRs (33.33, 33.33, 33.34); s1 appears twice.
        Map<UUID, BigDecimal> out = Margins.spread(Map.of(apex, d("15480.00"), group, d("100.00")), List.of(
                new Margins.Covered(apex, s1), new Margins.Covered(apex, s1), new Margins.Covered(apex, s2), new Margins.Covered(apex, s3),
                new Margins.Covered(group, s1), new Margins.Covered(group, s2), new Margins.Covered(group, s3)));
        assertThat(out.get(s1)).isEqualByComparingTo("5193.33");
        assertThat(out.get(s2)).isEqualByComparingTo("5193.33");
        assertThat(out.get(s3)).isEqualByComparingTo("5193.34");
        assertThat(out.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("15580.00");
    }

    @Test
    void aChargeWithNoCoveredShipmentIsSpreadOverNothing() {
        assertThat(Margins.spread(Map.of(UUID.randomUUID(), d("10000")), List.of())).isEmpty();
    }

    @Test
    void marginsAreGroupedByLaneLargestRevenueFirst() {
        List<ShipmentMargin> rows = List.of(row("Pune → Mumbai", "500", "300"), row("Pune → Mumbai", "300", "350"),
                row("Pune → Nashik", "1000", "100"));
        var g = Margins.group(rows, ShipmentMargin::lane);
        assertThat(g).extracting(BillingReportService.GroupMargin::key).containsExactly("Pune → Nashik", "Pune → Mumbai");
        assertThat(g.get(1).shipments()).isEqualTo(2);
        assertThat(g.get(1).margin()).isEqualByComparingTo("150");
        assertThat(g.get(1).marginPct()).isEqualByComparingTo("18.8");
        assertThat(Margins.pct(d("10"), BigDecimal.ZERO)).isNull();
    }

    @Test
    void thePeriodIsCheckedAndLanesNamed() {
        BillingReportService.check(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));
        assertThatThrownBy(() -> BillingReportService.check(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 11, 1)))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> BillingReportService.check(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 30)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("92 days");
        assertThat(BillingReportService.lane(" Pune ", null)).isEqualTo("Pune → ?");
    }

    private static ShipmentMargin row(String lane, String revenue, String cost) {
        BigDecimal r = d(revenue), c = d(cost);
        return new ShipmentMargin(UUID.randomUUID(), "OC1", LocalDate.of(2026, 11, 3), "Apex", lane, r, c, BigDecimal.ZERO,
                BigDecimal.ZERO, c, r.subtract(c), Margins.pct(r.subtract(c), r));
    }
}
