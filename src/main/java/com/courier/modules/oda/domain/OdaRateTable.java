package com.courier.modules.oda.domain;

import com.courier.shared.exception.BusinessRuleException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * An ODA table: a row per distance slab, a column per weight slab. {@code distances} (km) and {@code weights} (kg) are each
 * slab's upper end, rising; the last of each is null, "anything above". {@code rates.get(distance).get(weight)} is written
 * as {@link OdaRate} reads it.
 */
public record OdaRateTable(List<Integer> distances, List<Integer> weights, List<List<String>> rates) {

    static final int MAX_SLABS = 30;

    /** The same table checked, its rates in their one written form; refuses anything missing, naming the slab. */
    public OdaRateTable checked() {
        requireSlabs(distances, "distance", "km", 5000);
        requireSlabs(weights, "weight", "kg", 100000);
        if (rates == null || rates.size() != distances.size()) {
            throw new BusinessRuleException("Give the rates of every distance slab.");
        }
        List<List<String>> clean = new ArrayList<>();
        for (int d = 0; d < distances.size(); d++) {
            List<String> row = rates.get(d);
            if (row == null || row.size() != weights.size()) {
                throw new BusinessRuleException("%s: give a rate for every weight slab.".formatted(slab(distances, d, "km")));
            }
            List<String> out = new ArrayList<>();
            for (int w = 0; w < weights.size(); w++) {
                try {
                    out.add(OdaRate.parse(row.get(w)).toString());
                } catch (BusinessRuleException e) {
                    throw new BusinessRuleException("%s, %s: %s.".formatted(slab(distances, d, "km"), slab(weights, w, "kg"), e.getMessage()));
                }
            }
            clean.add(List.copyOf(out));
        }
        // Not List.copyOf: the open last slab is null.
        return new OdaRateTable(new ArrayList<>(distances), new ArrayList<>(weights), List.copyOf(clean));
    }

    private static void requireSlabs(List<Integer> slabs, String what, String unit, int max) {
        if (slabs == null || slabs.isEmpty()) {
            throw new BusinessRuleException("Add at least one %s slab.".formatted(what));
        }
        if (slabs.size() > MAX_SLABS) {
            throw new BusinessRuleException("At most %d %s slabs.".formatted(MAX_SLABS, what));
        }
        int before = 0;
        for (int i = 0; i < slabs.size(); i++) {
            Integer to = slabs.get(i);
            boolean last = i == slabs.size() - 1;
            if (last != (to == null)) {
                throw new BusinessRuleException(last ? "The last %s slab must be \"Above\", with no upper limit.".formatted(what)
                        : "Only the last %s slab may be without an upper limit.".formatted(what));
            }
            if (to != null) {
                if (to <= before || to > max) {
                    throw new BusinessRuleException("The %s slabs must rise, each a full number of %s up to %d (%d after %d)."
                            .formatted(what, unit, max, to, before));
                }
                before = to;
            }
        }
    }

    public BigDecimal charge(int km, BigDecimal kg) {
        return OdaRate.parse(rates.get(index(distances, BigDecimal.valueOf(km))).get(index(weights, kg))).charge(kg);
    }

    private static int index(List<Integer> slabs, BigDecimal value) {
        for (int i = 0; i < slabs.size() - 1; i++) {
            if (value.compareTo(BigDecimal.valueOf(slabs.get(i))) <= 0) {
                return i;
            }
        }
        return slabs.size() - 1;
    }

    /** "Up to 50 km", "51 to 100 km", "Above 300 km". */
    static String slab(List<Integer> slabs, int i, String unit) {
        Integer to = slabs.get(i);
        if (i == 0) {
            return to == null ? "Any " + unit : "Up to " + to + " " + unit;
        }
        return to == null ? "Above " + slabs.get(i - 1) + " " + unit : (slabs.get(i - 1) + 1) + " to " + to + " " + unit;
    }
}
