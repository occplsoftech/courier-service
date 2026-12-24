package com.courier.modules.cashbill.application;

import com.courier.modules.pricing.domain.RoundingRule;
import com.courier.modules.shipment.domain.ShipmentCharge;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Splits what a cash booking was charged into a GST bill. Nothing is priced again: the bill's total is exactly what the
 * customer was charged (net amount + later additional charges), and its GST the GST charged at booking. The one exception
 * is {@link #withGst}, for a booking charged without GST whose customer needs a GST bill.
 *
 * <ul>
 *   <li>Appointment delivery and additional charges carry no GST (as at booking): shown as non-taxable.</li>
 *   <li>CGST and SGST are equal halves; an odd paisa goes to the round-off.</li>
 *   <li>The rate is the company's when it explains the GST charged; otherwise (older bookings, another rate at the
 *       time) it is worked back from the amounts.</li>
 * </ul>
 */
final class CashBillTax {

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final String OTHER = "Other charges";
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    /** The GST at the company rate may differ this much from the GST charged (each charge was rounded on its own). */
    private static final BigDecimal TOLERANCE = new BigDecimal("0.10");

    private CashBillTax() {
    }

    record Line(String label, BigDecimal amount) {
    }

    /** {@code gstWhole}: before halving, so it can be an odd paisa more than {@link #gst}. */
    record Figures(List<Line> lines, BigDecimal taxable, BigDecimal nonTaxable, BigDecimal gstPercent, BigDecimal gstWhole,
                   BigDecimal cgst, BigDecimal sgst, BigDecimal igst, BigDecimal roundOff, BigDecimal total) {
        BigDecimal gst() {
            return cgst.add(sgst).add(igst);
        }
    }

    static Figures of(ShipmentCharge c, BigDecimal expenses, BigDecimal companyGstPercent, boolean intraState) {
        BigDecimal gst = money(c.getGstAmount());
        BigDecimal exempt = money(c.getAppointmentDeliveryCharge());
        BigDecimal nonTaxable = exempt.add(money(expenses));
        BigDecimal total = money(c.getNetAmount()).add(money(expenses));
        BigDecimal taxable = money(money(c.getNetAmount()).subtract(nz(c.getRoundOff())).subtract(gst).subtract(exempt)).max(ZERO);
        return split(lines(c, taxable), taxable, nonTaxable, percent(taxable, gst, companyGstPercent), gst, total, intraState);
    }

    /** GST added on the bill to a booking that was charged none: on top of the taxable value, rounded as bookings are. */
    static Figures withGst(Figures f, BigDecimal percent, RoundingRule rounding, boolean intraState) {
        BigDecimal gst = money(f.taxable().multiply(percent).divide(HUNDRED, 4, RoundingMode.HALF_UP));
        BigDecimal total = money(rounding.apply(f.taxable().add(f.nonTaxable()).add(gst)));
        return split(f.lines(), f.taxable(), f.nonTaxable(), money(percent), gst, total, intraState);
    }

    /** Several bookings as one, all at the same rate: the sums, with CGST and SGST halved on the whole. */
    static Figures sum(List<Figures> all, boolean intraState) {
        if (all.size() == 1) {
            return all.get(0);
        }
        BigDecimal taxable = ZERO, nonTaxable = ZERO, gst = ZERO, total = ZERO;
        Map<String, BigDecimal> byLabel = new LinkedHashMap<>();
        for (Figures f : all) {
            taxable = taxable.add(f.taxable());
            nonTaxable = nonTaxable.add(f.nonTaxable());
            gst = gst.add(f.gstWhole());
            total = total.add(f.total());
            f.lines().forEach(l -> byLabel.merge(l.label(), l.amount(), BigDecimal::add));
        }
        BigDecimal other = byLabel.remove(OTHER);
        List<Line> lines = new ArrayList<>();
        byLabel.forEach((label, amount) -> add(lines, label, amount));
        add(lines, OTHER, other);
        return split(lines, taxable, nonTaxable, all.get(0).gstPercent(), gst, total, intraState);
    }

    private static Figures split(List<Line> lines, BigDecimal taxable, BigDecimal nonTaxable, BigDecimal percent, BigDecimal gst,
                                 BigDecimal total, boolean intraState) {
        BigDecimal cgst = ZERO, sgst = ZERO, igst = ZERO;
        if (intraState) {
            cgst = gst.divide(new BigDecimal("2"), 2, RoundingMode.DOWN);
            sgst = cgst;
        } else {
            igst = gst;
        }
        BigDecimal roundOff = total.subtract(taxable).subtract(nonTaxable).subtract(cgst).subtract(sgst).subtract(igst);
        return new Figures(lines, taxable, nonTaxable, percent, gst, cgst, sgst, igst, roundOff, total);
    }

    /** The named charges, then Other for what they leave over (so the lines always add up to the taxable value). */
    private static List<Line> lines(ShipmentCharge c, BigDecimal taxable) {
        List<Line> out = new ArrayList<>();
        add(out, "Freight", c.getFreight());
        add(out, "Docket", c.getDocketCharge());
        add(out, "Mathadi", c.getMathadiCharge());
        add(out, "Packing", c.getPackingCharge());
        add(out, "Fuel surcharge", nz(c.getFuelCharge()).add(nz(c.getCardFuelCharge())));
        add(out, "FOV / insurance", nz(c.getInsuranceCharge()).add(nz(c.getCardFovCharge())));
        add(out, "ODA", c.getOdaCharge());
        add(out, "Door delivery", c.getDoorDeliveryCharge());
        add(out, OTHER, taxable.subtract(out.stream().map(Line::amount).reduce(ZERO, BigDecimal::add)));
        return out;
    }

    private static void add(List<Line> out, String label, BigDecimal amount) {
        BigDecimal v = money(amount);
        if (v.signum() != 0) {
            out.add(new Line(label, v));
        }
    }

    private static BigDecimal percent(BigDecimal taxable, BigDecimal gst, BigDecimal company) {
        if (gst.signum() == 0 || taxable.signum() == 0) {
            return ZERO;
        }
        BigDecimal rate = nz(company);
        if (taxable.multiply(rate).divide(HUNDRED, 4, RoundingMode.HALF_UP).subtract(gst).abs().compareTo(TOLERANCE) <= 0) {
            return money(rate);
        }
        return gst.multiply(HUNDRED).divide(taxable, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal money(BigDecimal v) {
        return nz(v).setScale(2, RoundingMode.HALF_UP);
    }
}
