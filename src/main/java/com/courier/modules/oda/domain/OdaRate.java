package com.courier.modules.oda.domain;

import com.courier.shared.exception.BusinessRuleException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One cell of an ODA table, as typed on the screen and in the Excel sheet: {@code 300} per shipment, {@code 7/kg}, or
 * {@code 7/kg min 500}. The same writing as the Customer Charges table.
 */
public record OdaRate(BigDecimal amount, boolean perKg, BigDecimal min) {

    private static final BigDecimal MAX = new BigDecimal("100000");
    private static final Pattern FORM = Pattern.compile(
            "(\\d{1,6}(?:\\.\\d{1,2})?)(\\s*/\\s*kg)?(?:\\s*min\\s*(\\d{1,6}(?:\\.\\d{1,2})?))?", Pattern.CASE_INSENSITIVE);

    public static OdaRate parse(String text) {
        String t = text == null ? "" : text.replace("₹", "").replace(",", "").trim();
        if (t.isEmpty()) {
            throw new BusinessRuleException("the amount is empty (type 0 for no charge)");
        }
        Matcher m = FORM.matcher(t);
        if (!m.matches()) {
            throw new BusinessRuleException("\"%s\" is not a rate: type 300, 7/kg or 7/kg min 500".formatted(shown(t)));
        }
        boolean perKg = m.group(2) != null;
        BigDecimal min = m.group(3) == null ? null : new BigDecimal(m.group(3));
        if (min != null && !perKg) {
            throw new BusinessRuleException("\"%s\": a minimum goes with a per kg rate".formatted(shown(t)));
        }
        BigDecimal amount = new BigDecimal(m.group(1));
        if (amount.compareTo(MAX) > 0 || min != null && min.compareTo(MAX) > 0) {
            throw new BusinessRuleException("\"%s\" is above ₹1,00,000".formatted(shown(t)));
        }
        return new OdaRate(amount, perKg, min);
    }

    /** What {@code kg} costs; a part of a kg counts as a full one. */
    public BigDecimal charge(BigDecimal kg) {
        BigDecimal raw = perKg ? amount.multiply(kg.setScale(0, RoundingMode.CEILING)) : amount;
        return (min != null && raw.compareTo(min) < 0 ? min : raw).setScale(2, RoundingMode.HALF_UP);
    }

    @Override
    public String toString() {
        return plain(amount) + (perKg ? "/kg" : "") + (min == null ? "" : " min " + plain(min));
    }

    static String plain(BigDecimal v) {
        return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString();
    }

    private static String shown(String t) {
        return t.length() > 30 ? t.substring(0, 30) + "…" : t;
    }
}
