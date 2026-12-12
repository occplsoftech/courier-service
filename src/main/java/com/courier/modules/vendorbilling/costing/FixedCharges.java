package com.courier.modules.vendorbilling.costing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/**
 * The money of a monthly fixed charge for one month (spec "Monthly fixed charges per customer"). Pure: no database.
 * A customer's window is the part of the month it is covered on this card version; pro-rata charges the amount for the
 * days covered, otherwise the full amount; each LR above the cap adds the rate above cap.
 */
public final class FixedCharges {

    private FixedCharges() {
    }

    /** First and last day (inclusive). */
    public record Window(LocalDate from, LocalDate to) {
        public int days() {
            return (int) ChronoUnit.DAYS.between(from, to) + 1;
        }
    }

    /** The money: the fixed part, what the LRs above the cap add, and the working in words. */
    public record Charge(BigDecimal fixed, BigDecimal overCap, int lrs, int days, List<String> working) {
        public BigDecimal total() {
            return fixed.add(overCap);
        }
    }

    /**
     * Where the month, the card's validity and the customer's cover meet; empty when they don't. {@code cardTo} and
     * {@code coverTo} null = open.
     */
    public static Optional<Window> window(YearMonth month, LocalDate cardFrom, LocalDate cardTo, LocalDate coverFrom, LocalDate coverTo) {
        LocalDate from = max(month.atDay(1), max(cardFrom, coverFrom));
        LocalDate to = min(month.atEndOfMonth(), min(cardTo, coverTo));
        return from.isAfter(to) ? Optional.empty() : Optional.of(new Window(from, to));
    }

    /**
     * Whether a full-month (not pro-rata) charge falls to this card version: the one in force at the end of the
     * customer's covered days in the month, so two versions never both charge the full month.
     */
    public static boolean fullMonthHere(YearMonth month, LocalDate cardTo, LocalDate coverTo) {
        LocalDate lastCovered = min(month.atEndOfMonth(), coverTo);
        return cardTo == null || !cardTo.isBefore(lastCovered);
    }

    /** One customer's charge. */
    public static Charge perCustomer(YearMonth month, Window w, BigDecimal amount, boolean prorate, int lrs, Integer cap,
                                     BigDecimal overCapRate) {
        List<String> steps = new ArrayList<>();
        int dim = month.lengthOfMonth();
        BigDecimal fixed = part(amount, prorate, w.days(), dim, steps);
        BigDecimal over = overCap(lrs, cap, overCapRate, steps);
        return new Charge(fixed, over, lrs, w.days(), steps);
    }

    /** A group's charge: {@code windows} are the ticked customers' windows; the days are those at least one was covered. */
    public static Charge group(YearMonth month, List<Window> windows, BigDecimal amount, boolean prorate, int lrs, Integer cap,
                               BigDecimal overCapRate) {
        TreeSet<LocalDate> days = new TreeSet<>();
        for (Window w : windows) {
            for (LocalDate d = w.from(); !d.isAfter(w.to()); d = d.plusDays(1)) days.add(d);
        }
        List<String> steps = new ArrayList<>();
        BigDecimal fixed = part(amount, prorate, days.size(), month.lengthOfMonth(), steps);
        BigDecimal over = overCap(lrs, cap, overCapRate, steps);
        return new Charge(fixed, over, lrs, days.size(), steps);
    }

    private static BigDecimal part(BigDecimal amount, boolean prorate, int days, int dim, List<String> steps) {
        BigDecimal a = amount == null ? BigDecimal.ZERO : amount;
        if (!prorate || days >= dim) {
            steps.add("Monthly amount %s%s".formatted(plain(a), days >= dim ? " (full month)" : " (full month charged for part of it)"));
            return a.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal v = a.multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(dim), 2, RoundingMode.HALF_UP);
        steps.add("Pro-rata: %s × %d ÷ %d days = %s".formatted(plain(a), days, dim, plain(v)));
        return v;
    }

    private static BigDecimal overCap(int lrs, Integer cap, BigDecimal rate, List<String> steps) {
        if (cap == null || rate == null) {
            steps.add("%d LR(s) in the month".formatted(lrs));
            return BigDecimal.ZERO.setScale(2);
        }
        int extra = Math.max(0, lrs - cap);
        BigDecimal v = rate.multiply(BigDecimal.valueOf(extra)).setScale(2, RoundingMode.HALF_UP);
        steps.add(extra == 0 ? "%d LR(s), within the cap of %d".formatted(lrs, cap)
                : "%d LR(s) above the cap of %d × %s = %s".formatted(extra, cap, plain(rate), plain(v)));
        return v;
    }

    /** The later day; null (open) counts as nothing. */
    private static LocalDate max(LocalDate a, LocalDate b) {
        if (a == null) return b;
        return b == null || a.isAfter(b) ? a : b;
    }

    /** The earlier day; null (open-ended) counts as no limit. */
    private static LocalDate min(LocalDate a, LocalDate b) {
        if (a == null) return b;
        return b == null || a.isBefore(b) ? a : b;
    }

    static String plain(BigDecimal v) {
        return v.stripTrailingZeros().scale() <= 0 ? v.setScale(0, RoundingMode.UNNECESSARY).toPlainString()
                : v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
