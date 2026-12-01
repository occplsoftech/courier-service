package com.courier.modules.shipment.application;

import org.springframework.security.access.prepost.PreAuthorize;

import java.util.Arrays;
import java.util.List;

/** Test helper: which methods of a class carry a {@code @PreAuthorize} expression naming a role. */
public final class PreAuthorizeScan {

    private PreAuthorizeScan() {
    }

    /** Names (sorted, distinct) of the declared methods whose {@code @PreAuthorize} value contains {@code role}. */
    public static List<String> methodsAdmitting(Class<?> type, String role) {
        return Arrays.stream(type.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(PreAuthorize.class))
                .filter(m -> m.getAnnotation(PreAuthorize.class).value().contains("'" + role + "'"))
                .map(java.lang.reflect.Method::getName)
                .distinct()
                .sorted()
                .toList();
    }
}
