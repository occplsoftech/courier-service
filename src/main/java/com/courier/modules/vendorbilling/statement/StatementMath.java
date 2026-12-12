package com.courier.modules.vendorbilling.statement;

import com.courier.modules.vendorbilling.domain.GstType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A statement's money (design: phase 4). Pure, no database.
 * GST is worked out per (type, rate) group on the group's taxable, not summed from lines. Forward GST is charged by
 * the partner and paid to them; RCM GST is ours to pay the government and never reaches the partner.
 * <pre>
 *   invoice value = taxable + forward GST
 *   net           = invoice value − TDS − collections + brought forward      (negative = receivable from the partner)
 * </pre>
 */
public final class StatementMath {

    private StatementMath() {
    }

    /** One taxable amount (a cost line, or a note with its sign) and the GST it carries. */
    public record Taxed(GstType type, BigDecimal rate, BigDecimal taxable) {
    }

    public record GstGroup(GstType type, BigDecimal rate, BigDecimal taxable, BigDecimal gst) {
    }

    public record Totals(BigDecimal taxable, List<GstGroup> gst, BigDecimal forwardGst, BigDecimal rcmGst,
                         BigDecimal invoiceValue) {
    }

    public static Totals totals(List<Taxed> items) {
        Map<String, BigDecimal> groups = new LinkedHashMap<>();
        Map<String, Taxed> keyOf = new LinkedHashMap<>();
        BigDecimal taxable = BigDecimal.ZERO;
        for (Taxed t : items) {
            GstType type = t.type() == null ? GstType.NONE : t.type();
            BigDecimal rate = type == GstType.NONE || t.rate() == null ? BigDecimal.ZERO : t.rate().stripTrailingZeros();
            String k = type + "|" + rate.toPlainString();
            groups.merge(k, t.taxable(), BigDecimal::add);
            keyOf.putIfAbsent(k, new Taxed(type, rate, null));
            taxable = taxable.add(t.taxable());
        }
        List<GstGroup> out = new ArrayList<>();
        BigDecimal forward = BigDecimal.ZERO;
        BigDecimal rcm = BigDecimal.ZERO;
        for (Map.Entry<String, BigDecimal> e : groups.entrySet()) {
            Taxed k = keyOf.get(e.getKey());
            BigDecimal base = e.getValue().setScale(2, RoundingMode.HALF_UP);
            BigDecimal gst = k.type() == GstType.NONE ? BigDecimal.ZERO.setScale(2)
                    : base.multiply(k.rate()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            out.add(new GstGroup(k.type(), k.rate(), base, gst));
            if (k.type() == GstType.FORWARD) forward = forward.add(gst);
            if (k.type() == GstType.RCM) rcm = rcm.add(gst);
        }
        out.sort(Comparator.comparing((GstGroup g) -> g.type().ordinal()).thenComparing(GstGroup::rate));
        taxable = taxable.setScale(2, RoundingMode.HALF_UP);
        return new Totals(taxable, out, forward, rcm, taxable.add(forward));
    }

    public static BigDecimal net(BigDecimal invoiceValue, BigDecimal tds, BigDecimal collections, BigDecimal broughtForward) {
        return invoiceValue.subtract(tds).subtract(collections).add(broughtForward).setScale(2, RoundingMode.HALF_UP);
    }
}
