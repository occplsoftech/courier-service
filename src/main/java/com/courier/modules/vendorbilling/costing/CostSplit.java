package com.courier.modules.vendorbilling.costing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Splits a cost line's amount over the boxes it pays for, by billed kg (design: correction 4). Each shipment's share is its
 * billed kg over the line's billed kg; within a shipment each box's share follows its own weight (equal when the boxes
 * weren't weighed). Shares are rounded to paise and the rounding difference goes to the heaviest box, so the shares
 * always add up to the line exactly.
 */
public final class CostSplit {

    private CostSplit() {
    }

    /** One box to split over: its shipment (parcel ref) and its weight (null or 0 = not weighed). */
    public record BoxIn(UUID boxId, String parcelRef, BigDecimal weightKg) {
    }

    public record BoxShare(UUID boxId, BigDecimal billedKg, BigDecimal amount) {
    }

    /**
     * @param amount      the line's amount to split (taxable)
     * @param kgByParcel  billed kg per parcel ref, as the engine worked it out
     * @param boxes       the boxes, grouped by parcel ref
     */
    public static List<BoxShare> split(BigDecimal amount, Map<String, BigDecimal> kgByParcel, List<BoxIn> boxes) {
        if (boxes.isEmpty()) return List.of();
        Map<String, List<BoxIn>> byParcel = new LinkedHashMap<>();
        boxes.forEach(b -> byParcel.computeIfAbsent(b.parcelRef(), k -> new ArrayList<>()).add(b));

        // billed kg per box: the parcel's billed kg shared by box weight (equal if unweighed)
        Map<UUID, BigDecimal> kg = new LinkedHashMap<>();
        byParcel.forEach((ref, list) -> {
            BigDecimal parcelKg = kgByParcel.getOrDefault(ref, BigDecimal.ZERO);
            BigDecimal weights = list.stream().map(b -> positive(b.weightKg())).reduce(BigDecimal.ZERO, BigDecimal::add);
            for (BoxIn b : list) {
                BigDecimal part = weights.signum() > 0
                        ? parcelKg.multiply(positive(b.weightKg())).divide(weights, 3, RoundingMode.HALF_UP)
                        : parcelKg.divide(BigDecimal.valueOf(list.size()), 3, RoundingMode.HALF_UP);
                kg.put(b.boxId(), part);
            }
        });
        BigDecimal totalKg = kg.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);

        List<BoxShare> out = new ArrayList<>();
        BigDecimal given = BigDecimal.ZERO;
        UUID heaviest = null;
        BigDecimal heaviestKg = BigDecimal.valueOf(-1);
        int n = kg.size();
        for (Map.Entry<UUID, BigDecimal> e : kg.entrySet()) {
            BigDecimal share = totalKg.signum() > 0
                    ? amount.multiply(e.getValue()).divide(totalKg, 2, RoundingMode.HALF_UP)
                    : amount.divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP);
            out.add(new BoxShare(e.getKey(), e.getValue(), share));
            given = given.add(share);
            if (e.getValue().compareTo(heaviestKg) > 0) { heaviestKg = e.getValue(); heaviest = e.getKey(); }
        }
        BigDecimal diff = amount.setScale(2, RoundingMode.HALF_UP).subtract(given);
        if (diff.signum() != 0) {
            UUID h = heaviest;
            out.replaceAll(s -> s.boxId().equals(h) ? new BoxShare(s.boxId(), s.billedKg(), s.amount().add(diff)) : s);
        }
        return out;
    }

    private static BigDecimal positive(BigDecimal v) {
        return v == null || v.signum() <= 0 ? BigDecimal.ZERO : v;
    }
}
