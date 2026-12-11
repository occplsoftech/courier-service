package com.courier.modules.vendorbilling.rating;

import com.courier.modules.vendorbilling.domain.AddonCalc;
import com.courier.modules.vendorbilling.domain.AddonCode;
import com.courier.modules.vendorbilling.domain.CompareLevel;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.WeightType;
import com.courier.modules.vendorbilling.rating.RateTerms.Addon;
import com.courier.modules.vendorbilling.rating.RateTerms.Card;
import com.courier.modules.vendorbilling.rating.RateTerms.Destination;
import com.courier.modules.vendorbilling.rating.RateTerms.Line;
import com.courier.modules.vendorbilling.rating.RateTerms.Parcel;
import com.courier.modules.vendorbilling.rating.RateTerms.Piece;
import com.courier.modules.vendorbilling.rating.RateTerms.Slab;
import com.courier.modules.vendorbilling.rating.RateTerms.Unit;
import com.courier.modules.vendorbilling.rating.RatingResult.AddonAmount;
import com.courier.shared.exception.BusinessRuleException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * The pricing engine: one pure function from a card and a unit to an amount. The same inputs always give the same
 * result, so a cost line can be recomputed from what it stores.
 *
 * <p>Order (design doc, correction 5): billed weight; the most specific line for the leg and lane; base freight by the
 * line's basis; the line's minimum; percentage add-ons; flat add-ons; each add-on's own minimum; amounts rounded to
 * paise. A FREE line is 0 and takes only add-ons entered for its leg.
 */
public final class RateEngine {

    /** Cubic centimetres in a cubic foot. */
    static final BigDecimal CM3_PER_CFT = new BigDecimal("28316.846592");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private RateEngine() {
    }

    /** Lane levels, most specific first. */
    public enum LaneLevel {
        PINCODE("Pincode"), CITY_WITH_ORIGIN("City from origin"), CITY("City"), DISTRICT("District"), ZONE("Zone"),
        DEFAULT("Default");

        public final String label;

        LaneLevel(String label) {
            this.label = label;
        }
    }

    public static RatingResult price(Card card, Unit unit) {
        if (unit.parcels().isEmpty()) throw new BusinessRuleException("Nothing to price: the unit has no shipments.");
        List<String> steps = new ArrayList<>();

        // 1. weights
        Map<String, BigDecimal> kgByParcel = new LinkedHashMap<>();
        for (Parcel p : unit.parcels()) kgByParcel.put(p.ref(), parcelKg(card, p));
        BigDecimal kg = card.compareLevel() == CompareLevel.LR ? lrKg(card, unit.parcels())
                : kgByParcel.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        int boxes = unit.parcels().stream().mapToInt(p -> Math.max(1, p.pieces().size())).sum();
        steps.add("Billed weight %s kg (%s) · %d box(es)".formatted(plain(kg), weightNote(card), boxes));

        // 2. line
        Match m = match(card, unit)
                .orElseThrow(() -> new BusinessRuleException("No rate line for %s to %s on this card."
                        .formatted(legName(unit), where(unit.destination()))));
        Line line = m.line();
        steps.add("Line: %s (%s)".formatted(line.laneLabel() == null ? m.level().label : line.laneLabel(), m.level().label));

        // 3. freight and the line's minimum
        RateBasis basis = line.basis();
        BigDecimal freight;
        if (basis == RateBasis.PCT_OF_FORWARD && unit.parcels().stream().anyMatch(p -> p.forwardFreight() == null)) {
            if (line.fallbackBasis() == null) {
                throw new BusinessRuleException("The forward freight is not known and the line has no fallback rate.");
            }
            basis = line.fallbackBasis();
            steps.add("Forward freight not known: fallback " + basis);
            freight = freight(withRate(line, basis, line.fallbackRate()), basis, kg, boxes, unit, steps);
        } else {
            freight = freight(line, basis, kg, boxes, unit, steps);
        }
        if (basis != RateBasis.FREE && line.minCharge() != null && freight.compareTo(line.minCharge()) < 0) {
            steps.add("Minimum charge %s applies".formatted(plain(line.minCharge())));
            freight = line.minCharge();
        }
        freight = money(freight);

        // 4. add-ons: percentages first, then flat ones; each with its own minimum
        boolean free = line.basis() == RateBasis.FREE;
        List<Addon> addons = card.addons().stream()
                .filter(a -> a.leg() == null ? !free : a.leg() == unit.leg())
                .sorted(Comparator.comparing((Addon a) -> !isPercent(a.calc())))
                .toList();
        List<AddonAmount> amounts = new ArrayList<>();
        for (Addon a : addons) {
            addon(a, freight, kg, unit, card).ifPresent(amounts::add);
        }
        BigDecimal total = amounts.stream().map(AddonAmount::amount).reduce(freight, BigDecimal::add);
        return new RatingResult(unit.leg(), line.id(), m.level().name(), line.laneLabel(), basis, kg, boxes, freight,
                List.copyOf(amounts), money(total), kgByParcel, List.copyOf(steps));
    }

    // ---------------------------------------------------------------- weight

    /** A parcel's billed kg: per piece compared and rounded (PIECE), or as one LR (LR). */
    static BigDecimal parcelKg(Card card, Parcel p) {
        if (card.compareLevel() == CompareLevel.LR) return lrKg(card, List.of(p));
        BigDecimal sum = BigDecimal.ZERO;
        for (Piece piece : pieces(p)) {
            BigDecimal kg = card.weightType() == WeightType.ACTUAL ? actual(piece) : actual(piece).max(volumetric(card, piece));
            sum = sum.add(roundUp(kg, card.step()));
        }
        return sum;
    }

    static BigDecimal lrKg(Card card, List<Parcel> parcels) {
        BigDecimal act = BigDecimal.ZERO;
        BigDecimal vol = BigDecimal.ZERO;
        for (Parcel p : parcels) {
            for (Piece piece : pieces(p)) {
                act = act.add(actual(piece));
                vol = vol.add(volumetric(card, piece));
            }
        }
        return roundUp(card.weightType() == WeightType.ACTUAL ? act : act.max(vol), card.step());
    }

    private static List<Piece> pieces(Parcel p) {
        return p.pieces().isEmpty() ? List.of(new Piece(BigDecimal.ZERO, null, null, null)) : p.pieces();
    }

    private static BigDecimal actual(Piece p) {
        return p.actualKg() == null ? BigDecimal.ZERO : p.actualKg();
    }

    static BigDecimal volumetric(Card card, Piece p) {
        if (p.lengthCm() == null || p.widthCm() == null || p.heightCm() == null) return BigDecimal.ZERO;
        BigDecimal cm3 = p.lengthCm().multiply(p.widthCm()).multiply(p.heightCm());
        if (positive(card.cftFactor())) return cm3.multiply(card.cftFactor()).divide(CM3_PER_CFT, 6, RoundingMode.HALF_UP);
        if (positive(card.divisor())) return cm3.divide(card.divisor(), 6, RoundingMode.HALF_UP);
        return BigDecimal.ZERO;
    }

    /** Rounds up to a multiple of {@code step} (no step: unchanged). */
    static BigDecimal roundUp(BigDecimal kg, BigDecimal step) {
        if (!positive(step)) return kg.stripTrailingZeros();
        BigDecimal units = kg.divide(step, 0, RoundingMode.CEILING);
        return units.multiply(step).stripTrailingZeros();
    }

    // ---------------------------------------------------------------- lane

    record Match(Line line, LaneLevel level) {
    }

    /** The most specific line for the unit's leg and destination; a line with a matching origin city beats one without. */
    static Optional<Match> match(Card card, Unit unit) {
        Destination d = unit.destination();
        return card.lines().stream()
                .filter(l -> l.leg() == unit.leg())
                .filter(l -> l.originCityId() == null || (d != null && l.originCityId().equals(d.originCityId())))
                .map(l -> levelOf(l, d).map(level -> new Match(l, level)))
                .flatMap(Optional::stream)
                .min(Comparator.comparing((Match x) -> x.level().ordinal())
                        .thenComparing(x -> x.line().originCityId() == null));
    }

    /** The level at which the line matches the destination, or empty when it doesn't. */
    static Optional<LaneLevel> levelOf(Line l, Destination d) {
        if (!l.destPincodes().isEmpty()) {
            return d != null && d.pincode() != null && l.destPincodes().contains(d.pincode().trim())
                    ? Optional.of(LaneLevel.PINCODE) : Optional.empty();
        }
        if (l.destCityId() != null) {
            if (d == null || !l.destCityId().equals(d.cityId())) return Optional.empty();
            return Optional.of(l.originCityId() != null ? LaneLevel.CITY_WITH_ORIGIN : LaneLevel.CITY);
        }
        if (l.destDistrictId() != null) {
            return d != null && l.destDistrictId().equals(d.districtId()) ? Optional.of(LaneLevel.DISTRICT) : Optional.empty();
        }
        if (l.destZone() != null && !l.destZone().isBlank()) {
            return d != null && d.zone() != null && l.destZone().trim().equalsIgnoreCase(d.zone().trim())
                    ? Optional.of(LaneLevel.ZONE) : Optional.empty();
        }
        return Optional.of(LaneLevel.DEFAULT);
    }

    /** The level a line sits at regardless of destination (for the duplicate check). */
    public static LaneLevel levelOf(Line l) {
        if (!l.destPincodes().isEmpty()) return LaneLevel.PINCODE;
        if (l.destCityId() != null) return l.originCityId() != null ? LaneLevel.CITY_WITH_ORIGIN : LaneLevel.CITY;
        if (l.destDistrictId() != null) return LaneLevel.DISTRICT;
        if (l.destZone() != null && !l.destZone().isBlank()) return LaneLevel.ZONE;
        return LaneLevel.DEFAULT;
    }

    // ---------------------------------------------------------------- freight

    private static BigDecimal freight(Line l, RateBasis basis, BigDecimal kg, int boxes, Unit unit, List<String> steps) {
        BigDecimal rate = nz(l.rate());
        BigDecimal f;
        switch (basis) {
            case PER_KG -> {
                BigDecimal k = kg.max(nz(l.minKg()));
                f = k.multiply(rate);
                steps.add("Freight: %s kg × %s = %s".formatted(plain(k), plain(rate), plain(money(f))));
            }
            case SLAB_KG -> {
                BigDecimal k = kg.max(nz(l.minKg()));
                Slab s = l.slabs().stream()
                        .filter(x -> k.compareTo(x.fromKg()) >= 0 && (x.toKg() == null || k.compareTo(x.toKg()) < 0))
                        .findFirst()
                        .orElseThrow(() -> new BusinessRuleException("No weight slab covers %s kg.".formatted(plain(k))));
                f = k.multiply(s.rate());
                steps.add("Freight: %s kg × %s (slab %s–%s kg) = %s".formatted(plain(k), plain(s.rate()), plain(s.fromKg()),
                        s.toKg() == null ? "" : plain(s.toKg()), plain(money(f))));
            }
            case BASE_PLUS_KG -> {
                BigDecimal step = positive(l.extraKgStep()) ? l.extraKgStep() : BigDecimal.ONE;
                BigDecimal extra = kg.subtract(nz(l.baseKg())).max(BigDecimal.ZERO);
                BigDecimal units = extra.divide(step, 0, RoundingMode.CEILING);
                f = nz(l.baseAmount()).add(units.multiply(rate));
                steps.add("Freight: %s for the first %s kg + %s × %s = %s".formatted(plain(nz(l.baseAmount())),
                        plain(nz(l.baseKg())), plain(units), plain(rate), plain(money(f))));
            }
            case PER_BOX -> {
                f = BigDecimal.valueOf(boxes).multiply(rate);
                steps.add("Freight: %d box(es) × %s = %s".formatted(boxes, plain(rate), plain(money(f))));
            }
            case BOX_MIN_PLUS_KG -> {
                BigDecimal boxPart = BigDecimal.valueOf(boxes).multiply(nz(l.boxRate())).max(nz(l.minCharge()));
                BigDecimal over = kg.subtract(nz(l.minKg())).max(BigDecimal.ZERO);
                f = boxPart.add(over.multiply(nz(l.excessRate())));
                steps.add("Freight: max(%d × %s, %s) + %s kg × %s = %s".formatted(boxes, plain(nz(l.boxRate())),
                        plain(nz(l.minCharge())), plain(over), plain(nz(l.excessRate())), plain(money(f))));
            }
            case PER_LR -> {
                f = rate;
                steps.add("Freight: %s per LR".formatted(plain(rate)));
            }
            case PER_TRIP -> {
                int trips = Math.max(1, unit.trips());
                f = BigDecimal.valueOf(trips).multiply(rate);
                steps.add("Freight: %d trip(s) × %s = %s".formatted(trips, plain(rate), plain(money(f))));
            }
            case PCT_OF_VALUE -> {
                BigDecimal value = sum(unit, Parcel::declaredValue);
                f = value.multiply(nz(l.pct())).divide(HUNDRED, 6, RoundingMode.HALF_UP);
                steps.add("Freight: %s%% of value %s = %s".formatted(plain(nz(l.pct())), plain(value), plain(money(f))));
            }
            case PCT_OF_FORWARD -> {
                BigDecimal fwd = sum(unit, Parcel::forwardFreight);
                f = fwd.multiply(nz(l.pct())).divide(HUNDRED, 6, RoundingMode.HALF_UP);
                steps.add("Freight: %s%% of forward freight %s = %s".formatted(plain(nz(l.pct())), plain(fwd), plain(money(f))));
            }
            case FREE -> {
                f = BigDecimal.ZERO;
                steps.add("Free leg");
            }
            default -> throw new BusinessRuleException("This basis can't price a parcel: " + basis);
        }
        return f;
    }

    private static Line withRate(Line l, RateBasis basis, BigDecimal rate) {
        return new Line(l.id(), l.leg(), l.destPincodes(), l.originCityId(), l.destCityId(), l.destDistrictId(), l.destZone(),
                l.laneLabel(), basis, rate, rate, l.minKg(), l.minCharge(), l.excessRate(), l.baseAmount(), l.baseKg(),
                l.extraKgStep(), l.pct(), null, null, l.slabs());
    }

    // ---------------------------------------------------------------- add-ons

    private static Optional<AddonAmount> addon(Addon a, BigDecimal freight, BigDecimal kg, Unit unit, Card card) {
        Predicate<Parcel> concerns = switch (a.code()) {
            case ODA -> Parcel::oda;
            case APPOINTMENT -> Parcel::appointment;
            case OFFICE_PICKUP -> Parcel::officePickup;
            default -> p -> true;
        };
        List<Parcel> ps = unit.parcels().stream().filter(concerns).toList();
        if (ps.isEmpty()) return Optional.empty();
        boolean conditional = a.code() == AddonCode.ODA || a.code() == AddonCode.APPOINTMENT || a.code() == AddonCode.OFFICE_PICKUP;
        BigDecimal v = nz(a.value());
        BigDecimal qty;
        String unitName;
        switch (a.calc()) {
            case PER_LR, PER_PICKUP -> { qty = BigDecimal.valueOf(conditional ? ps.size() : 1); unitName = "LR"; }
            case PER_BOX -> { qty = BigDecimal.valueOf(ps.stream().mapToInt(p -> Math.max(1, p.pieces().size())).sum()); unitName = "box"; }
            case PER_KG -> {
                qty = ps.size() == unit.parcels().size() ? kg
                        : ps.stream().map(p -> parcelKg(card, p)).reduce(BigDecimal.ZERO, BigDecimal::add);
                unitName = "kg";
            }
            case PER_ATTEMPT -> { qty = BigDecimal.valueOf(ps.stream().mapToInt(Parcel::attempts).sum()); unitName = "attempt"; }
            case PER_DAY -> { qty = BigDecimal.valueOf(ps.stream().mapToInt(Parcel::demurrageDays).sum()); unitName = "day"; }
            case PCT_OF_FREIGHT -> { qty = freight; unitName = "%"; }
            case PCT_OF_VALUE -> { qty = ps.stream().map(p -> nz(p.declaredValue())).reduce(BigDecimal.ZERO, BigDecimal::add); unitName = "%"; }
            default -> throw new IllegalStateException(a.calc().name());
        }
        if (qty.signum() <= 0) return Optional.empty();
        BigDecimal amount = isPercent(a.calc()) ? qty.multiply(v).divide(HUNDRED, 6, RoundingMode.HALF_UP) : qty.multiply(v);
        String working = isPercent(a.calc()) ? "%s%% of %s".formatted(plain(v), plain(qty))
                : "%s %s × %s".formatted(plain(qty), unitName, plain(v));
        if (a.minValue() != null && amount.compareTo(a.minValue()) < 0) {
            amount = a.minValue();
            working += ", minimum " + plain(a.minValue());
        }
        return Optional.of(new AddonAmount(a.code(), money(amount), working));
    }

    private static boolean isPercent(AddonCalc c) {
        return c == AddonCalc.PCT_OF_FREIGHT || c == AddonCalc.PCT_OF_VALUE;
    }

    // ---------------------------------------------------------------- helpers

    private static BigDecimal sum(Unit u, java.util.function.Function<Parcel, BigDecimal> f) {
        return u.parcels().stream().map(f).map(RateEngine::nz).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static boolean positive(BigDecimal v) {
        return v != null && v.signum() > 0;
    }

    static String plain(BigDecimal v) {
        return v == null ? "0" : v.stripTrailingZeros().toPlainString();
    }

    private static String weightNote(Card c) {
        if (c.weightType() == WeightType.ACTUAL) return "actual";
        String vol = positive(c.cftFactor()) ? "CFT " + plain(c.cftFactor()) : positive(c.divisor()) ? "divisor " + plain(c.divisor()) : "no volumetric";
        return "chargeable, %s, per %s, step %s kg".formatted(vol, c.compareLevel() == CompareLevel.LR ? "LR" : "piece",
                positive(c.step()) ? plain(c.step()) : "none");
    }

    private static String legName(Unit u) {
        return u.leg().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static String where(Destination d) {
        if (d == null) return "this destination";
        return d.pincode() != null ? "pincode " + d.pincode() : d.zone() != null ? "zone " + d.zone() : "this destination";
    }
}
