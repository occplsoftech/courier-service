package com.courier.modules.vendorbilling.report;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** Pure sums for the vendor billing reports: spreading monthly fixed charges and grouping margins. */
final class Margins {

    private Margins() {
    }

    /** A covered shipment of a monthly fixed charge (the charge's cost line id and the shipment). */
    record Covered(UUID fixedLineId, UUID shipmentId) {
    }

    /**
     * Spreads each monthly fixed charge evenly over the distinct shipments it covered that month (spec: "for margin
     * reports the fixed amount is spread over that customer's LRs in the month"; a group's over all its LRs). Each share
     * is rounded to paise and the last shipment takes the rounding difference, so the shares add up to the charge.
     * A charge that covered no shipment is spread over nothing.
     */
    static Map<UUID, BigDecimal> spread(Map<UUID, BigDecimal> charges, List<Covered> covered) {
        Map<UUID, List<UUID>> byCharge = new LinkedHashMap<>();
        for (Covered c : covered) {
            List<UUID> ss = byCharge.computeIfAbsent(c.fixedLineId(), k -> new ArrayList<>());
            if (!ss.contains(c.shipmentId())) ss.add(c.shipmentId());
        }
        Map<UUID, BigDecimal> out = new HashMap<>();
        byCharge.forEach((charge, ships) -> {
            BigDecimal total = charges.get(charge);
            if (total == null || ships.isEmpty()) return;
            BigDecimal each = total.divide(BigDecimal.valueOf(ships.size()), 2, RoundingMode.HALF_UP);
            BigDecimal given = BigDecimal.ZERO;
            for (int i = 0; i < ships.size(); i++) {
                BigDecimal share = i == ships.size() - 1 ? total.subtract(given) : each;
                given = given.add(share);
                out.merge(ships.get(i), share, BigDecimal::add);
            }
        });
        return out;
    }

    /** Margin as a % of revenue, one decimal; null when there is no revenue. */
    static BigDecimal pct(BigDecimal margin, BigDecimal revenue) {
        if (revenue == null || revenue.signum() == 0) return null;
        return margin.multiply(BigDecimal.valueOf(100)).divide(revenue, 1, RoundingMode.HALF_UP);
    }

    /** Totals of shipments by a key (lane, customer), largest revenue first. */
    static List<BillingReportService.GroupMargin> group(List<BillingReportService.ShipmentMargin> rows,
                                                        Function<BillingReportService.ShipmentMargin, String> key) {
        Map<String, BigDecimal[]> sums = new LinkedHashMap<>();
        Map<String, Long> counts = new HashMap<>();
        for (var r : rows) {
            String k = key.apply(r);
            BigDecimal[] s = sums.computeIfAbsent(k, x -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
            s[0] = s[0].add(r.revenue());
            s[1] = s[1].add(r.cost());
            counts.merge(k, 1L, Long::sum);
        }
        List<BillingReportService.GroupMargin> out = new ArrayList<>();
        sums.forEach((k, s) -> {
            BigDecimal margin = s[0].subtract(s[1]);
            out.add(new BillingReportService.GroupMargin(k, counts.get(k), s[0], s[1], margin, pct(margin, s[0])));
        });
        out.sort(Comparator.comparing(BillingReportService.GroupMargin::revenue).reversed()
                .thenComparing(BillingReportService.GroupMargin::key));
        return out;
    }
}
