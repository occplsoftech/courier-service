package com.courier.modules.vendorbilling.costing;

import com.courier.modules.vendorbilling.domain.CollectionComponent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Pure: what a delivered collect-at-delivery shipment's partner collected and keeps. The amounts collected, by component:
 * <ul>
 *   <li>a portal COD shipment (its freight paid online): the COD amount and the COD fee;</li>
 *   <li>a to-pay or counter COD shipment: its freight, the to-pay charge, the docket (AWB) charge and any COD fee.</li>
 * </ul>
 * The partner keeps its card's share of each (none when the card has no share for it), rounded to paise.
 */
public final class CollectionShares {

    private CollectionShares() {
    }

    /** The shipment's money, as booked. */
    public record Booked(boolean cashOnDelivery, BigDecimal codAmount, BigDecimal freight, BigDecimal toPayCharge,
                         BigDecimal docket, BigDecimal codFee) {
    }

    public record Share(CollectionComponent component, BigDecimal amount, BigDecimal pct, BigDecimal share) {
    }

    public static Map<CollectionComponent, BigDecimal> collected(Booked b) {
        Map<CollectionComponent, BigDecimal> m = new EnumMap<>(CollectionComponent.class);
        if (b.cashOnDelivery() && pos(b.codAmount())) {
            put(m, CollectionComponent.COD, b.codAmount());
            put(m, CollectionComponent.COD_FEE, b.codFee());
        } else {
            put(m, CollectionComponent.TOPAY_FREIGHT, b.freight());
            put(m, CollectionComponent.TOPAY_CHARGE, b.toPayCharge());
            put(m, CollectionComponent.DOCKET, b.docket());
            put(m, CollectionComponent.COD_FEE, b.codFee());
        }
        return m;
    }

    public static List<Share> shares(Map<CollectionComponent, BigDecimal> collected, Map<CollectionComponent, BigDecimal> pct) {
        List<Share> out = new ArrayList<>();
        collected.forEach((c, amount) -> {
            BigDecimal p = pct.getOrDefault(c, BigDecimal.ZERO);
            BigDecimal share = amount.multiply(p).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            out.add(new Share(c, amount, p.setScale(2, RoundingMode.HALF_UP), share));
        });
        return out;
    }

    private static void put(Map<CollectionComponent, BigDecimal> m, CollectionComponent c, BigDecimal v) {
        if (pos(v)) m.put(c, v.setScale(2, RoundingMode.HALF_UP));
    }

    private static boolean pos(BigDecimal v) {
        return v != null && v.signum() > 0;
    }
}
