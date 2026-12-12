package com.courier.modules.vendorbilling.application;

import com.courier.modules.vendorbilling.application.RateCardCommand.AddonCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.FixedCustomerCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.LineCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.ShareCmd;
import com.courier.modules.vendorbilling.application.RateCardCommand.SlabCmd;
import com.courier.modules.vendorbilling.domain.AddonCalc;
import com.courier.modules.vendorbilling.domain.GstType;
import com.courier.modules.vendorbilling.domain.FixedMode;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.RateBasis;
import com.courier.modules.vendorbilling.domain.WeightType;
import com.courier.modules.vendorbilling.rating.RateEngine;
import com.courier.modules.vendorbilling.rating.RateEngine.LaneLevel;
import com.courier.modules.vendorbilling.rating.RateTerms;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What a card must satisfy before it is sent for approval (a draft may be saved incomplete), and the small helpers the
 * form and the engine share. Pure: no database.
 */
public final class RateCardRules {

    static final int MAX_LINES = 500;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TEN = BigDecimal.TEN;
    private static final Set<RateBasis> FALLBACKS = EnumSet.of(RateBasis.PER_KG, RateBasis.PER_BOX, RateBasis.PER_LR);

    private RateCardRules() {
    }

    /** Every reason the card can't be sent for approval, in form order; empty when it can. */
    public static List<String> problems(RateCardCommand c) {
        List<String> out = new ArrayList<>();
        if (c.validFrom() == null) out.add("Enter the date the card starts.");
        if (c.validFrom() != null && c.validTo() != null && c.validTo().isBefore(c.validFrom())) {
            out.add("The end date is before the start date.");
        }
        if (c.weightType() == WeightType.CHARGEABLE && !positive(c.volumetricDivisor()) && !positive(c.cftFactor())) {
            out.add("A chargeable-weight card needs the volumetric divisor (e.g. 4500) or the CFT factor.");
        }
        if (c.roundingStep() == null || c.roundingStep().signum() <= 0 || c.roundingStep().compareTo(TEN) > 0) {
            out.add("The rounding step must be above 0 and at most 10 kg (usually 0.5 or 1).");
        }
        if (c.gstType() != null && c.gstType() != GstType.NONE
                && (c.gstRate() == null || c.gstRate().signum() <= 0 || c.gstRate().compareTo(BigDecimal.valueOf(28)) > 0)) {
            out.add("Enter the GST rate (above 0, at most 28%).");
        }
        if (c.lines().isEmpty()) out.add("Add at least one rate line.");
        if (c.lines().size() > MAX_LINES) out.add("A card holds at most " + MAX_LINES + " lines.");
        for (int i = 0; i < c.lines().size(); i++) {
            for (String p : lineProblems(c.lines().get(i))) out.add("Line " + (i + 1) + ": " + p);
        }
        out.addAll(ties(c.lines()));
        out.addAll(fixedOverlaps(c.lines()));
        Set<String> addonKeys = new HashSet<>();
        for (AddonCmd a : c.addons()) {
            String name = a.code() == null ? "An add-on" : label(a.code().name());
            if (a.code() == null || a.calc() == null) { out.add("Choose what each add-on is and how it is worked out."); continue; }
            if (a.value() == null || a.value().signum() < 0) out.add(name + ": enter its amount (0 or more).");
            if (isPercent(a.calc()) && a.value() != null && a.value().compareTo(HUNDRED) > 0) out.add(name + ": a percentage is at most 100.");
            if (a.minValue() != null && a.minValue().signum() < 0) out.add(name + ": the minimum can't be negative.");
            if (!addonKeys.add(a.code() + "/" + a.leg())) out.add(name + " is entered twice for " + legLabel(a.leg()) + ".");
        }
        Set<Object> comps = new HashSet<>();
        for (ShareCmd s : c.shares()) {
            if (s.component() == null) { out.add("Choose the component of each to-pay share."); continue; }
            if (s.vendorSharePct() == null || s.vendorSharePct().signum() < 0 || s.vendorSharePct().compareTo(HUNDRED) > 0) {
                out.add(label(s.component().name()) + ": the vendor's share is 0 to 100%.");
            }
            if (!comps.add(s.component())) out.add(label(s.component().name()) + " is entered twice.");
        }
        return out;
    }

    static List<String> lineProblems(LineCmd l) {
        List<String> out = new ArrayList<>();
        if (l.leg() == null) out.add("choose the leg.");
        if (l.basis() == null) { out.add("choose how it is priced."); return out; }
        if (l.basis() == RateBasis.MONTHLY_FIXED) return fixedProblems(l);
        int laneKinds = (pincodes(l.destPincodes()).isEmpty() ? 0 : 1) + (l.destCityId() == null ? 0 : 1)
                + (l.destDistrictId() == null ? 0 : 1) + (blank(l.destZone()) ? 0 : 1);
        if (laneKinds > 1) out.add("give one destination only: pincodes, a city, a district or a zone.");
        List<String> badPins = Arrays.stream(split(l.destPincodes())).filter(p -> !p.matches("\\d{6}")).toList();
        if (!badPins.isEmpty()) out.add("these aren't 6-digit pincodes: " + String.join(", ", badPins) + ".");
        for (BigDecimal v : Arrays.asList(l.rate(), l.boxRate(), l.minKg(), l.minCharge(), l.excessRate(), l.baseAmount(),
                l.baseKg(), l.extraKgStep(), l.pct(), l.fallbackRate())) {
            if (v != null && v.signum() < 0) { out.add("amounts can't be negative."); break; }
        }
        switch (l.basis()) {
            case PER_KG, PER_BOX, PER_LR, PER_TRIP -> { if (!positive(l.rate())) out.add("enter the rate."); }
            case SLAB_KG -> out.addAll(slabProblems(l.slabs()));
            case BASE_PLUS_KG -> {
                if (l.baseAmount() == null || l.baseKg() == null) out.add("enter the base amount and the kg it covers.");
                if (l.rate() == null) out.add("enter the rate for each extra step.");
            }
            case BOX_MIN_PLUS_KG -> {
                if (!positive(l.boxRate())) out.add("enter the rate per box.");
                if (l.excessRate() == null || l.minKg() == null) out.add("enter the kg included and the rate per kg above it.");
            }
            case PCT_OF_VALUE -> { if (!positive(l.pct())) out.add("enter the percentage of the value."); }
            case PCT_OF_FORWARD -> {
                if (!positive(l.pct())) out.add("enter the percentage of the forward freight.");
                if (l.leg() != null && l.leg() != Leg.RTO && l.leg() != Leg.REVERSE_PICKUP) {
                    out.add("a share of the forward freight is only for RTO or reverse pickup.");
                }
            }
            case FREE -> { }
            default -> out.add("this basis isn't available yet.");
        }
        if (l.fallbackBasis() != null) {
            if (l.basis() != RateBasis.PCT_OF_FORWARD) out.add("only a share of forward freight takes a fallback.");
            else if (!FALLBACKS.contains(l.fallbackBasis())) out.add("the fallback is per kg, per box or per LR.");
            else if (!positive(l.fallbackRate())) out.add("enter the fallback rate.");
        }
        return out;
    }

    /** A monthly fixed line: no lane; the ticked customers, their dates and the amounts for the mode. */
    static List<String> fixedProblems(LineCmd l) {
        List<String> out = new ArrayList<>();
        boolean lane = !blank(l.destPincodes()) || l.originCityId() != null
                || l.destCityId() != null || l.destDistrictId() != null || !blank(l.destZone());
        if (lane) out.add("a monthly fixed line has no destination: it covers the ticked customers wherever they go.");
        if (l.fixedMode() == null) out.add("choose an amount per customer or one amount for the group.");
        if (l.customers().isEmpty()) { out.add("tick at least one customer."); return out; }
        Set<UUID> seen = new HashSet<>();
        boolean dates = false;
        boolean amounts = false;
        boolean caps = false;
        for (FixedCustomerCmd f : l.customers()) {
            if (f.customerId() == null) { out.add("choose each ticked customer."); continue; }
            if (!seen.add(f.customerId())) out.add("a customer is ticked twice.");
            if (f.coveredFrom() == null || (f.coveredTo() != null && f.coveredTo().isBefore(f.coveredFrom()))) dates = true;
            if (l.fixedMode() == FixedMode.PER_CUSTOMER) {
                if (!positive(f.monthlyAmount())) amounts = true;
                if (badCap(f.lrCap(), f.overCapRate())) caps = true;
            }
        }
        if (dates) out.add("give each customer the date it is covered from (and to, if it ends), the end not before the start.");
        if (amounts) out.add("enter each customer's monthly amount.");
        if (caps) out.add("give a customer's LR cap and its rate above the cap together (cap 0 or more).");
        if (l.fixedMode() == FixedMode.GROUP) {
            if (!positive(l.groupAmount())) out.add("enter the group's monthly amount.");
            if (badCap(l.groupLrCap(), l.groupOverCapRate())) out.add("give the group's LR cap and its rate above the cap together (cap 0 or more).");
        }
        return out;
    }

    private static boolean badCap(Integer cap, BigDecimal rate) {
        if (cap == null && rate == null) return false;
        return cap == null || rate == null || cap < 0 || rate.signum() < 0;
    }

    /** A customer on two monthly fixed lines of the same leg at the same time would be charged twice. */
    static List<String> fixedOverlaps(List<LineCmd> lines) {
        Set<String> out = new LinkedHashSet<>();
        List<LineCmd> fixed = lines.stream().filter(l -> l.basis() == RateBasis.MONTHLY_FIXED && l.leg() != null).toList();
        for (int i = 0; i < fixed.size(); i++) {
            for (int j = i + 1; j < fixed.size(); j++) {
                if (fixed.get(i).leg() != fixed.get(j).leg()) continue;
                for (FixedCustomerCmd a : fixed.get(i).customers()) {
                    for (FixedCustomerCmd b : fixed.get(j).customers()) {
                        if (a.customerId() != null && a.customerId().equals(b.customerId()) && overlap(a, b)) {
                            out.add("A customer is ticked on two monthly fixed lines for %s at the same time; keep one."
                                    .formatted(legLabel(fixed.get(i).leg())));
                        }
                    }
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static boolean overlap(FixedCustomerCmd a, FixedCustomerCmd b) {
        if (a.coveredFrom() == null || b.coveredFrom() == null) return true;
        boolean aEndsBefore = a.coveredTo() != null && a.coveredTo().isBefore(b.coveredFrom());
        boolean bEndsBefore = b.coveredTo() != null && b.coveredTo().isBefore(a.coveredFrom());
        return !aEndsBefore && !bEndsBefore;
    }

    static List<String> slabProblems(List<SlabCmd> slabs) {
        if (slabs.isEmpty()) return List.of("add the weight slabs.");
        List<SlabCmd> sorted = slabs.stream()
                .sorted(Comparator.comparing(s -> s.fromKg() == null ? BigDecimal.ZERO : s.fromKg())).toList();
        List<String> out = new ArrayList<>();
        BigDecimal expect = BigDecimal.ZERO;
        for (int i = 0; i < sorted.size(); i++) {
            SlabCmd s = sorted.get(i);
            if (s.fromKg() == null || s.rate() == null || s.rate().signum() < 0) { out.add("each slab needs its from-kg and rate."); break; }
            if (s.fromKg().compareTo(expect) != 0) {
                out.add(i == 0 ? "the first slab starts at 0 kg." : "slabs must follow on without gaps or overlaps (one starts at %s kg)."
                        .formatted(plain(s.fromKg())));
                break;
            }
            boolean last = i == sorted.size() - 1;
            if (s.toKg() == null && !last) { out.add("only the last slab may be open-ended."); break; }
            if (s.toKg() != null && s.toKg().compareTo(s.fromKg()) <= 0) { out.add("a slab ends after it starts."); break; }
            expect = s.toKg();
        }
        return out;
    }

    /** Two lines that would price the same leg to the same lane at the same level: the card can't be approved. */
    static List<String> ties(List<LineCmd> lines) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Set<String> reported = new LinkedHashSet<>();
        for (LineCmd l : lines) {
            if (l.leg() == null || l.basis() == null || l.basis() == RateBasis.MONTHLY_FIXED) continue;
            String base = l.leg() + "|" + l.originCityId() + "|";
            List<String> keys;
            Set<String> pins = pincodes(l.destPincodes());
            if (!pins.isEmpty()) keys = pins.stream().map(p -> base + "PIN|" + p).toList();
            else if (l.destCityId() != null) keys = List.of(base + "CITY|" + l.destCityId());
            else if (l.destDistrictId() != null) keys = List.of(base + "DISTRICT|" + l.destDistrictId());
            else if (!blank(l.destZone())) keys = List.of(base + "ZONE|" + l.destZone().trim().toUpperCase(Locale.ROOT));
            else keys = List.of(base + "DEFAULT");
            for (String k : keys) {
                if (!seen.add(k)) {
                    String[] parts = k.split("\\|");
                    String where = switch (parts[2]) {
                        case "PIN" -> "pincode " + parts[3];
                        case "CITY" -> "the same city";
                        case "DISTRICT" -> "the same district";
                        case "ZONE" -> "zone " + parts[3];
                        default -> "every destination (default)";
                    };
                    reported.add("Two lines price %s to %s%s; keep one.".formatted(legLabel(l.leg()), where,
                            l.originCityId() == null ? "" : " from the same origin"));
                }
            }
        }
        out.addAll(reported);
        return out;
    }

    // ---------------------------------------------------------------- helpers shared with the service

    /** Pincodes from a list separated by commas or spaces, in order, without repeats. */
    public static Set<String> pincodes(String raw) {
        return Arrays.stream(split(raw)).filter(p -> p.matches("\\d{6}")).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String[] split(String raw) {
        if (raw == null || raw.isBlank()) return new String[0];
        return raw.trim().split("[,;\\s]+");
    }

    /** The lane in words, from the names of its city / district (looked up by the caller). */
    public static String laneLabel(LineCmd l, Function<UUID, String> cityName, Function<UUID, String> districtName) {
        Set<String> pins = pincodes(l.destPincodes());
        String dest;
        if (!pins.isEmpty()) {
            List<String> first = pins.stream().limit(5).toList();
            dest = "Pincode" + (pins.size() > 1 ? "s " : " ") + String.join(", ", first) + (pins.size() > 5 ? " +" + (pins.size() - 5) : "");
        } else if (l.destCityId() != null) dest = Objects.requireNonNullElse(cityName.apply(l.destCityId()), "City");
        else if (l.destDistrictId() != null) dest = Objects.requireNonNullElse(districtName.apply(l.destDistrictId()), "District") + " district";
        else if (!blank(l.destZone())) dest = "Zone " + l.destZone().trim().toUpperCase(Locale.ROOT);
        else dest = "All destinations";
        if (l.originCityId() != null) dest += " from " + Objects.requireNonNullElse(cityName.apply(l.originCityId()), "origin city");
        return dest.length() > 200 ? dest.substring(0, 200) : dest;
    }

    /** The level a command line sits at (for display). */
    public static LaneLevel level(RateTerms.Line l) {
        return RateEngine.levelOf(l);
    }

    static boolean isPercent(AddonCalc c) {
        return c == AddonCalc.PCT_OF_FREIGHT || c == AddonCalc.PCT_OF_VALUE;
    }

    /** For use mid-sentence: "last mile", "RTO", "every leg". */
    static String legLabel(Leg leg) {
        if (leg == null) return "every leg";
        return leg == Leg.RTO ? "RTO" : leg.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    static String label(String code) {
        String s = code.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static boolean positive(BigDecimal v) {
        return v != null && v.signum() > 0;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
