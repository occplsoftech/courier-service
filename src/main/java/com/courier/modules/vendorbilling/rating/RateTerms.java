package com.courier.modules.vendorbilling.rating;

import com.courier.modules.vendorbilling.domain.AddonCalc;
import com.courier.modules.vendorbilling.domain.AddonCode;
import com.courier.modules.vendorbilling.domain.CompareLevel;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.WeightType;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** A rate card as the engine reads it: plain values, no database. Built from the entities by {@code RateCardMapper}. */
public final class RateTerms {

    private RateTerms() {
    }

    /**
     * The card header. {@code cftFactor} (kg per cubic foot), when set, is used instead of {@code divisor} (cm³ per kg).
     * {@code step} rounds weights up (0.5 or 1 kg).
     */
    public record Card(WeightType weightType, BigDecimal divisor, BigDecimal cftFactor, CompareLevel compareLevel,
                       BigDecimal step, List<Line> lines, List<Addon> addons) {
    }

    /**
     * One rate line. The lane is at most one of: a list of destination pincodes, a destination city (optionally with an
     * origin city), a destination district, a destination zone; none = the card's default for the leg. {@code pct} and
     * add-on percentages are percent values (0.2 = 0.2%). {@code extraKgStep} is the step BASE_PLUS_KG charges each
     * extra weight in ({@code rate} is per step).
     */
    public record Line(UUID id, Leg leg, Set<String> destPincodes, UUID originCityId, UUID destCityId, UUID destDistrictId,
                       String destZone, String laneLabel, RateBasis basis, BigDecimal rate, BigDecimal boxRate,
                       BigDecimal minKg, BigDecimal minCharge, BigDecimal excessRate, BigDecimal baseAmount, BigDecimal baseKg,
                       BigDecimal extraKgStep, BigDecimal pct, RateBasis fallbackBasis, BigDecimal fallbackRate,
                       List<Slab> slabs) {

        public Line {
            destPincodes = destPincodes == null ? Set.of() : Set.copyOf(destPincodes);
            slabs = slabs == null ? List.of() : List.copyOf(slabs);
        }
    }

    /** A weight slab, from (inclusive) to (exclusive; null = no upper end), at a rate per kg. */
    public record Slab(BigDecimal fromKg, BigDecimal toKg, BigDecimal rate) {
    }

    /** A card add-on; {@code leg} null = every leg except FREE lines. */
    public record Addon(Leg leg, AddonCode code, AddonCalc calc, BigDecimal value, BigDecimal minValue) {
    }

    /** Where the unit goes: the destination pincode and what it resolves to, and the origin city. */
    public record Destination(String pincode, UUID originCityId, UUID cityId, UUID districtId, String zone) {
    }

    /** One box: actual weight and dimensions in cm (dimensions may be null: no volumetric weight). */
    public record Piece(BigDecimal actualKg, BigDecimal lengthCm, BigDecimal widthCm, BigDecimal heightCm) {
    }

    /**
     * One shipment in the unit. {@code forwardFreight} is the freight (without add-ons) of the same shipment's forward
     * leg, for PCT_OF_FORWARD lines.
     */
    public record Parcel(String ref, List<Piece> pieces, BigDecimal declaredValue, boolean oda, int attempts,
                         int demurrageDays, boolean appointment, boolean officePickup, BigDecimal forwardFreight) {

        public Parcel {
            pieces = pieces == null ? List.of() : List.copyOf(pieces);
        }
    }

    /** What one cost line covers: a destination, its shipments, and (for PER_TRIP) the number of trips. */
    public record Unit(Leg leg, Destination destination, List<Parcel> parcels, int trips) {

        public Unit {
            parcels = parcels == null ? List.of() : List.copyOf(parcels);
        }
    }
}
