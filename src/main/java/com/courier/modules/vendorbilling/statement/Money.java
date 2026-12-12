package com.courier.modules.vendorbilling.statement;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Rupees for people: ₹1,05,100.00 (Indian grouping). */
final class Money {

    private Money() {
    }

    static String inr(BigDecimal v) {
        BigDecimal a = v.setScale(2, RoundingMode.HALF_UP);
        String sign = a.signum() < 0 ? "−" : "";
        String[] parts = a.abs().toPlainString().split("\\.");
        String whole = parts[0];
        String grouped;
        if (whole.length() <= 3) {
            grouped = whole;
        } else {
            String last3 = whole.substring(whole.length() - 3);
            StringBuilder head = new StringBuilder(whole.substring(0, whole.length() - 3));
            for (int i = head.length() - 2; i > 0; i -= 2) head.insert(i, ',');
            grouped = head + "," + last3;
        }
        return sign + "₹" + grouped + "." + parts[1];
    }

    static String pct(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString() + "%";
    }
}
