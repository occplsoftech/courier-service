package com.courier.modules.vendorbilling.application;

import com.courier.modules.vendorbilling.domain.AddonCalc;
import com.courier.modules.vendorbilling.domain.AddonCode;
import com.courier.modules.vendorbilling.domain.BillingUnit;
import com.courier.modules.vendorbilling.domain.CollectionComponent;
import com.courier.modules.vendorbilling.domain.CompareLevel;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.WeightType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A whole draft card as the form sends it: header, lines (with slabs), add-ons and to-pay shares. Saving replaces the
 * draft's lines, add-ons and shares. Partner and role are read only when creating.
 */
public record RateCardCommand(UUID partnerId, PartnerRole partnerRole, LocalDate validFrom, LocalDate validTo,
                              BillingUnit billingUnit, WeightType weightType, BigDecimal volumetricDivisor,
                              BigDecimal cftFactor, CompareLevel compareLevel, BigDecimal roundingStep, GstType gstType,
                              BigDecimal gstRate, String notes, List<LineCmd> lines, List<AddonCmd> addons,
                              List<ShareCmd> shares) {

    public RateCardCommand {
        lines = lines == null ? List.of() : List.copyOf(lines);
        addons = addons == null ? List.of() : List.copyOf(addons);
        shares = shares == null ? List.of() : List.copyOf(shares);
    }

    /** {@code destPincodes}: pincodes separated by commas or spaces. */
    public record LineCmd(Leg leg, String destPincodes, UUID originCityId, UUID destCityId, UUID destDistrictId,
                          String destZone, RateBasis basis, BigDecimal rate, BigDecimal boxRate, BigDecimal minKg,
                          BigDecimal minCharge, BigDecimal excessRate, BigDecimal baseAmount, BigDecimal baseKg,
                          BigDecimal extraKgStep, BigDecimal pct, RateBasis fallbackBasis, BigDecimal fallbackRate,
                          List<SlabCmd> slabs) {

        public LineCmd {
            slabs = slabs == null ? List.of() : List.copyOf(slabs);
        }
    }

    public record SlabCmd(BigDecimal fromKg, BigDecimal toKg, BigDecimal rate) {
    }

    public record AddonCmd(Leg leg, AddonCode code, AddonCalc calc, BigDecimal value, BigDecimal minValue) {
    }

    public record ShareCmd(CollectionComponent component, BigDecimal vendorSharePct) {
    }
}
