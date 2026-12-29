package com.courier.modules.pricing.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Chargeable weight — {@code MAX(actualWeight, volumetricWeight)}: whichever is higher, the
 * actual weight or the L×W×H volumetric weight. A parcel's is rounded up to the next full kg (0.1 kg is
 * charged as 1 kg, 2.3 kg as 3 kg); a document keeps its grams, for the 250 g / 500 g rates (owner
 * 2026-12-28). What is a document is the package type's own mark, as for the rate cards. No company-wide minimum is applied (a
 * rate card's own minimum, where it has one, is part of that tariff and applied there)
 * — the weight every downstream step (rate slab matching, freight) prices against. This
 * is the courier-industry meaning of the term; it is a different quantity from
 * {@code rate.application.RateCalculationResult#chargeableWeight}, which is the weight
 * <i>billed after</i> slab/overage arithmetic on top of this one.
 */
public final class ChargeableWeightCalculator {

    /** The weight before the round-off, while {@link #beforeRoundOff} prices a booking on it; null otherwise. */
    private static final ThreadLocal<BigDecimal> BEFORE_ROUND_OFF = new ThreadLocal<>();

    private ChargeableWeightCalculator() {
    }

    public static BigDecimal calculate(BigDecimal actualWeight, BigDecimal volumetricWeight) {
        return actualWeight.max(volumetricWeight);
    }

    public static BigDecimal calculate(BigDecimal actualWeight, BigDecimal volumetricWeight, boolean document) {
        return charged(calculate(actualWeight, volumetricWeight), document);
    }

    /** The weight a document (as it is) or a parcel (the next full kg) is charged on. */
    public static BigDecimal charged(BigDecimal weight, boolean document) {
        if (document) {
            return weight;
        }
        BigDecimal rounded = roundUp(weight);
        BigDecimal before = BEFORE_ROUND_OFF.get();
        return before != null && rounded != null && rounded.compareTo(roundUp(before)) == 0 ? before : rounded;
    }

    /**
     * Runs {@code pricing} as before weights were rounded up: a parcel of {@code weight} is charged on that weight itself. Every
     * step that rounds (the shipment, a rate card, a rate structure) goes through {@link #charged}, so all of them price alike.
     * Used to tell what the round-off alone does to a saved booking's price; nothing else prices this way.
     */
    public static <T> T beforeRoundOff(BigDecimal weight, java.util.function.Supplier<T> pricing) {
        BEFORE_ROUND_OFF.set(weight);
        try {
            return pricing.get();
        } finally {
            BEFORE_ROUND_OFF.remove();
        }
    }

    /**
     * At least {@code minimum} kg for a parcel: a business customer's own minimum chargeable weight for the service type
     * (null: none). A document keeps its grams.
     */
    public static BigDecimal atLeast(BigDecimal weight, BigDecimal minimum, boolean document) {
        return document || weight == null || minimum == null || minimum.compareTo(weight) <= 0 ? weight : roundUp(minimum);
    }

    /** The next full kg: 0.1 is 1, 2 stays 2, 2.001 is 3. Null and zero are left as they are. */
    public static BigDecimal roundUp(BigDecimal weight) {
        if (weight == null) {
            return null;
        }
        BigDecimal rounded = weight.setScale(0, RoundingMode.CEILING);
        return rounded.compareTo(weight) == 0 ? weight : rounded.setScale(WeightCalculator.WEIGHT_SCALE);
    }
}
