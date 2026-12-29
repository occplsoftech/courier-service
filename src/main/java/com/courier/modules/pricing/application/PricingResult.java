package com.courier.modules.pricing.application;

import com.courier.modules.master.domain.Route;
import com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator;
import com.courier.modules.rate.domain.Rate;

import java.math.BigDecimal;
import java.util.List;

/**
 * The priced outcome of {@link PricingEngine#calculate}. Assembled by
 * {@code strategy.StandardPricingStrategy} from a spent {@link PricingContext}.
 * {@code api.PricingMapper} converts this to {@code api.dto.PricingResponse}.
 */
public record PricingResult(
        Route matchedRoute,
        Rate matchedRate,
        BigDecimal actualWeight,
        BigDecimal volumetricWeight,
        BigDecimal chargeableWeight,
        BigDecimal freight,
        BigDecimal fuelCharge,
        BigDecimal handlingCharge,
        BigDecimal odaCharge,
        BigDecimal insuranceCharge,
        /** Sum of every ACTIVE charge (from the {@code charge} module) matched to this
         *  booking's service type and weight/distance — zero when none are configured or
         *  none of their slabs cover this shipment. Null-free/never negative, same as
         *  every other line here. */
        BigDecimal applicableCharges,
        /** {@code applicableCharges} broken out by the matched {@code Charge}'s own name —
         *  see {@link ApplicableChargesCalculator.Line}. Empty, never null, when nothing
         *  matched. */
        List<ApplicableChargesCalculator.Line> applicableChargeLines,
        BigDecimal gstAmount,
        BigDecimal discountAmount,
        BigDecimal roundOff,
        BigDecimal netAmount,
        /** The Freight Factor grid cell's own factor, or the caller's override of it if one
         *  was supplied and accepted — null except on the Freight Factor fallback path (see
         *  {@code PricingEngineImpl.priceByDistanceAndWeight}), since the normal Route/Rate
         *  path never uses a freight factor at all. */
        BigDecimal appliedFreightFactor,
        /** The GST % {@code gstAmount} was worked out at. Null when not known: the company's booking GST %. */
        BigDecimal gstPercentage
) {
    public PricingResult(Route matchedRoute, Rate matchedRate, BigDecimal actualWeight, BigDecimal volumetricWeight,
                         BigDecimal chargeableWeight, BigDecimal freight, BigDecimal fuelCharge, BigDecimal handlingCharge,
                         BigDecimal odaCharge, BigDecimal insuranceCharge, BigDecimal applicableCharges,
                         List<ApplicableChargesCalculator.Line> applicableChargeLines, BigDecimal gstAmount,
                         BigDecimal discountAmount, BigDecimal roundOff, BigDecimal netAmount, BigDecimal appliedFreightFactor) {
        this(matchedRoute, matchedRate, actualWeight, volumetricWeight, chargeableWeight, freight, fuelCharge, handlingCharge,
                odaCharge, insuranceCharge, applicableCharges, applicableChargeLines, gstAmount, discountAmount, roundOff,
                netAmount, appliedFreightFactor, null);
    }
}
