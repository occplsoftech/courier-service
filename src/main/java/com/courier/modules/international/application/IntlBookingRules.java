package com.courier.modules.international.application;

import com.courier.modules.international.domain.IntlEnums.KycType;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Format rules of an international booking (IS027), shared by the request's Bean Validation and the booking service so
 * the API and the form agree: an Indian consigner mobile, an international consignee phone, a postal code where the
 * destination country uses one, and the shape of each KYC number. The web form mirrors these rules.
 */
public final class IntlBookingRules {

    /** Destination countries (ISO alpha-2) without a postal code in common use; every other country needs one. */
    public static final Set<String> NO_POSTCODE = Set.of(
            "AE", "AO", "BJ", "BO", "BW", "BZ", "CI", "CM", "FJ", "GH", "GY", "HK", "IE", "JM", "LY", "ML", "MO", "MW",
            "NA", "QA", "RW", "SC", "SR", "SY", "TG", "UG", "YE", "ZW");

    private static final Pattern INDIAN_MOBILE = Pattern.compile("[6-9][0-9]{9}");
    private static final Pattern PINCODE = Pattern.compile("[1-9][0-9]{5}");
    private static final Pattern ZIP = Pattern.compile("[A-Za-z0-9][A-Za-z0-9 -]{1,11}");
    private static final Pattern INTL_PHONE = Pattern.compile("\\+?[0-9][0-9 ()-]*");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    private IntlBookingRules() {
    }

    /** An Indian mobile as its 10 digits (spaces, dashes, a +91 / 91 / 0 prefix allowed); null when it is not one. */
    public static String indianMobile(String v) {
        if (v == null) {
            return null;
        }
        String d = v.trim().replaceAll("[\\s-]", "");
        if (d.startsWith("+91")) {
            d = d.substring(3);
        } else if (d.length() == 12 && d.startsWith("91")) {
            d = d.substring(2);
        } else if (d.length() == 11 && d.startsWith("0")) {
            d = d.substring(1);
        }
        return INDIAN_MOBILE.matcher(d).matches() ? d : null;
    }

    /** A 6-digit Indian pincode (not starting with 0). */
    public static boolean pincode(String v) {
        return v != null && PINCODE.matcher(v.trim()).matches();
    }

    /** An international phone: digits (with an optional +, spaces, dashes, brackets), 7 to 15 digits in all. */
    public static boolean intlPhone(String v) {
        if (v == null || !INTL_PHONE.matcher(v.trim()).matches()) {
            return false;
        }
        long digits = v.chars().filter(Character::isDigit).count();
        return digits >= 7 && digits <= 15;
    }

    public static boolean email(String v) {
        return v != null && EMAIL.matcher(v.trim()).matches();
    }

    public static boolean needsPostcode(String countryCode) {
        return countryCode != null && !NO_POSTCODE.contains(countryCode.trim().toUpperCase(Locale.ROOT));
    }

    /** A zip / postal code: letters, digits, space and dash, 2 to 12 characters. */
    public static boolean zip(String v) {
        return v != null && ZIP.matcher(v.trim()).matches();
    }

    /** The KYC number's shape for its type (spaces ignored, letters any case); a message when it is wrong, else null. */
    public static String kycProblem(KycType type, String number) {
        if (type == null || number == null || number.isBlank()) {
            return null;
        }
        String n = number.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        return switch (type) {
            case AADHAAR -> n.matches("[0-9]{12}") ? null : "The Aadhaar number has 12 digits.";
            case PAN -> n.matches("[A-Z]{5}[0-9]{4}[A-Z]") ? null : "The PAN looks like ABCDE1234F.";
            case GSTIN -> n.matches("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]") ? null
                    : "The GSTIN has 15 characters, like 27ABCDE1234F1Z5.";
            case PASSPORT -> n.matches("[A-Z0-9]{6,9}") ? null : "The passport number has 6 to 9 letters and digits.";
            case IEC -> n.matches("[A-Z0-9]{10}") ? null : "The IEC has 10 letters and digits.";
        };
    }
}
