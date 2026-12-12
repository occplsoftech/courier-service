package com.courier.modules.vendorbilling.statement;

import com.courier.modules.vendorbilling.domain.BillingPartner;
import com.courier.modules.vendorbilling.domain.Constitution;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * TDS on a partner's statement (design: TDS decision). Pure, no database.
 * <ul>
 *   <li>Exempt (transporter declaration on file): none.</li>
 *   <li>Rate: the partner's own rate if set, else by constitution (1% individual or HUF, 2% others); 20% without a PAN.</li>
 *   <li>Deducted once this statement is above the single threshold, or the financial year's total (earlier statements +
 *       this one) is above the annual threshold. Once due, it also covers earlier amounts this year that had none
 *       (catch-up).</li>
 *   <li>Rounded to whole rupees.</li>
 * </ul>
 * Section numbers and thresholds are partner settings the CA confirms, never code.
 */
public final class Tds {

    static final BigDecimal NO_PAN_RATE = new BigDecimal("20");

    private Tds() {
    }

    /** The partner's TDS settings. */
    public record Terms(String section, BigDecimal rate, Constitution constitution, String pan, boolean exempt,
                        String exemptReason, BigDecimal singleThreshold, BigDecimal annualThreshold) {
        public static Terms of(BillingPartner p) {
            return new Terms(p.getTdsSection(), p.getTdsRate(), p.getConstitution(), p.getPan(), p.isTdsExempt(),
                    p.getTdsExemptReason(), p.getTdsSingleThreshold(), p.getTdsAnnualThreshold());
        }
    }

    /** {@code base} is what the rate was applied to (this statement plus any catch-up). */
    public record Result(String section, BigDecimal rate, BigDecimal base, BigDecimal amount, String working) {
    }

    /**
     * @param taxable      this statement's taxable value
     * @param yearTaxable  taxable of this financial year's earlier statements
     * @param yearTdsBase  of that, the amount TDS has already been worked on
     */
    public static Result of(Terms t, BigDecimal taxable, BigDecimal yearTaxable, BigDecimal yearTdsBase) {
        String section = t.section() == null || t.section().isBlank() ? "194C" : t.section().trim();
        if (taxable.signum() <= 0) return none(section, "No TDS: nothing taxable on this statement.");
        if (t.exempt()) {
            return none(section, "No TDS: exempt" + (t.exemptReason() == null || t.exemptReason().isBlank() ? "."
                    : " (" + t.exemptReason().trim() + ")."));
        }
        BigDecimal single = nz(t.singleThreshold());
        BigDecimal annual = nz(t.annualThreshold());
        BigDecimal year = nz(yearTaxable).add(taxable);
        boolean overSingle = taxable.compareTo(single) > 0;
        boolean overAnnual = year.compareTo(annual) > 0;
        if (!overSingle && !overAnnual) {
            return none(section, "No TDS yet: this statement %s is within %s, and the year's total %s is within %s."
                    .formatted(Money.inr(taxable), Money.inr(single), Money.inr(year), Money.inr(annual)));
        }
        List<String> why = new ArrayList<>();
        BigDecimal rate;
        boolean noPan = t.pan() == null || t.pan().isBlank();
        if (noPan) {
            rate = NO_PAN_RATE;
            why.add("20% because no PAN is on file");
        } else if (t.rate() != null) {
            rate = t.rate();
            why.add(Money.pct(rate) + " as set for this partner");
        } else if (t.constitution() == Constitution.INDIVIDUAL || t.constitution() == Constitution.HUF) {
            rate = BigDecimal.ONE;
            why.add("1% for an individual or HUF");
        } else {
            rate = new BigDecimal("2");
            why.add("2% for a firm or company");
        }
        BigDecimal catchUp = overAnnual ? nz(yearTaxable).subtract(nz(yearTdsBase)).max(BigDecimal.ZERO) : BigDecimal.ZERO;
        BigDecimal base = taxable.add(catchUp);
        BigDecimal amount = base.multiply(rate).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).setScale(2);
        StringBuilder w = new StringBuilder("%s at %s on %s = %s".formatted(section, why.get(0), Money.inr(base), Money.inr(amount)));
        if (catchUp.signum() > 0) {
            w.append(". The year's total %s passed %s, so this includes %s billed earlier this year without TDS"
                    .formatted(Money.inr(year), Money.inr(annual), Money.inr(catchUp)));
        }
        w.append('.');
        return new Result(section, rate, base, amount, w.toString());
    }

    private static Result none(String section, String working) {
        return new Result(section, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO.setScale(2), working);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
