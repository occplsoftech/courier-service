package com.courier.modules.pricing.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Chargeable weight — {@code MAX(actualWeight, volumetricWeight)}, rounded up to the next full kg:
 * whichever is higher, the actual weight or the L×W×H volumetric weight (0.1 kg is charged as 1 kg,
 * 2.3 kg as 3 kg; owner 2026-12-28, documents and parcels alike). No company-wide minimum is applied (a
 * rate card's own minimum, where it has one, is part of that tariff and applied there)
 * — the weight every downstream step (rate slab matching, freight) prices against. This
 * is the courier-industry meaning of the term; it is a different quantity from
 * {@code rate.application.RateCalculationResult#chargeableWeight}, which is the weight
 * <i>billed after</i> slab/overage arithmetic on top of this one.
 */
public final class ChargeableWeightCalculator {

    private ChargeableWeightCalculator() {
    }

    public static BigDecimal calculate(BigDecimal actualWeight, BigDecimal volumetricWeight) {
        return roundUp(actualWeight.max(volumetricWeight));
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
