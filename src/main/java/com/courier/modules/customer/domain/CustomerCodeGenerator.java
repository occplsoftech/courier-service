package com.courier.modules.customer.domain;

import java.security.SecureRandom;

/**
 * Generates a customer code when the caller does not supply one — the common case
 * for a counter clerk registering a walk-in customer mid-booking, who has no reason
 * to invent a code by hand.
 *
 * <p>Same alphabet as {@code WalletNumberGenerator}: no {@code I O 0 1}, so a code
 * read off a receipt cannot be misread onto a different customer. The caller still
 * checks the unique index and retries on collision, same as a wallet number.
 *
 * <p>A business customer gets the next number of the series the previous software used instead ({@code OCCPL0190}).
 */
public final class CustomerCodeGenerator {

    private static final char[] ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String PREFIX = "CUST";
    private static final String BUSINESS_PREFIX = "OCCPL";

    private CustomerCodeGenerator() {
    }

    /** {@code OCCPL0001}: four digits, more past 9999. */
    public static String business(long number) {
        return "%s%04d".formatted(BUSINESS_PREFIX, number);
    }

    /** e.g. {@code CUST7K4M9PX2} — 12 characters, fits {@code VARCHAR(50)} with room to spare. */
    public static String generate() {
        StringBuilder out = new StringBuilder(PREFIX.length() + 8);
        out.append(PREFIX);
        for (int i = 0; i < 8; i++) {
            out.append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]);
        }
        return out.toString();
    }
}
