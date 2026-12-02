package com.courier.modules.partnerapi.application;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * How a partner call is signed, and how our status updates to the partner are signed (the same scheme both ways).
 *
 * <pre>
 *   string to sign = timestamp + "\n" + METHOD + "\n" + path (with ?query, if any) + "\n" + body
 *   signature      = lowercase hex of HMAC-SHA256(secret, string to sign)
 * </pre>
 * The timestamp is Unix seconds (X-Timestamp); a call more than five minutes off is refused, so a captured call cannot be
 * sent again later. The secret itself never travels: only the access key and the signature do.
 */
public final class PartnerSignature {

    /** Calls whose X-Timestamp is further than this from our clock are refused. */
    public static final long WINDOW_SECONDS = 300;

    private PartnerSignature() {
    }

    public static String stringToSign(String timestamp, String method, String pathWithQuery, String body) {
        return timestamp + "\n" + method.toUpperCase() + "\n" + pathWithQuery + "\n" + (body == null ? "" : body);
    }

    public static String sign(String secret, String stringToSign) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }

    /** Constant-time comparison: how long it takes says nothing about how much of a signature was right. */
    public static boolean matches(String expected, String given) {
        if (given == null) return false;
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                given.trim().toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    public static boolean fresh(String timestamp, long nowSeconds) {
        try {
            return Math.abs(nowSeconds - Long.parseLong(timestamp.trim())) <= WINDOW_SECONDS;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
