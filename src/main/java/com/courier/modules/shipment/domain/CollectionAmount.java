package com.courier.modules.shipment.domain;

import com.courier.shared.exception.BusinessRuleException;

import java.math.BigDecimal;

/**
 * Guards the amount a rider collects from the receiver against a slip of the keyboard. A receiver's mobile number typed
 * into the box once booked a 70 crore collection with a 1.4 crore COD charge (2026-12-24).
 */
public final class CollectionAmount {

    /** The most one shipment may collect. Any six or more leading digits of a mobile number are already above it. */
    public static final BigDecimal MAX = new BigDecimal("200000");

    private static final int MOBILE_DIGITS = 10;
    private static final int MOBILE_PREFIX = 6;

    private CollectionAmount() {
    }

    /** Refuses {@code amount} above {@link #MAX}, naming the likely slip when it starts one of {@code contacts}. */
    public static void requireReasonable(BigDecimal amount, String... contacts) {
        if (amount == null || amount.compareTo(MAX) <= 0) {
            return;
        }
        for (String contact : contacts) {
            if (startsMobile(amount, contact)) {
                throw new BusinessRuleException(
                        "The amount to collect looks like a mobile number. Enter the rupees to collect from the receiver.");
            }
        }
        throw new BusinessRuleException("The amount to collect cannot be more than ₹2,00,000 on one shipment. Check the amount.");
    }

    private static boolean startsMobile(BigDecimal amount, String contact) {
        if (contact == null) {
            return false;
        }
        String digits = contact.replaceAll("\\D", "");
        String mobile = digits.length() > MOBILE_DIGITS ? digits.substring(digits.length() - MOBILE_DIGITS) : digits;
        String typed = amount.toBigInteger().toString();
        return typed.length() >= MOBILE_PREFIX && mobile.startsWith(typed);
    }
}
