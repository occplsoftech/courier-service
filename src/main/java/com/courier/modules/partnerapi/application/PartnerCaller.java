package com.courier.modules.partnerapi.application;

import java.util.Optional;
import java.util.UUID;

/** Who a partner API call is from: the business customer and the key it used. Bound for the call by {@code PartnerAuthFilter}. */
public record PartnerCaller(UUID companyId, UUID customerId, UUID keyId, String keyName) {

    private static final ThreadLocal<PartnerCaller> CURRENT = new ThreadLocal<>();

    public static void set(PartnerCaller caller) {
        CURRENT.set(caller);
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static Optional<PartnerCaller> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static PartnerCaller require() {
        return current().orElseThrow(() -> new com.courier.shared.exception.UnauthorizedException(
                "Sign the call with your access key and secret."));
    }
}
