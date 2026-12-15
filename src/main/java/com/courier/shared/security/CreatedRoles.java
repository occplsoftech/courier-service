package com.courier.shared.security;

import com.courier.modules.company.domain.DefaultRoleCatalog;

import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Tells company-created roles from built-in ones. A caller holding at least one role
 * and no built-in role is a "created-role-only" caller and is kept to their own branch.
 */
public final class CreatedRoles {

    /** Every {@link Roles} role-name constant plus every {@link DefaultRoleCatalog} definition code. */
    public static final Set<String> BUILT_IN_ROLE_CODES = builtInCodes();

    private CreatedRoles() {
    }

    private static Set<String> builtInCodes() {
        Set<String> codes = new HashSet<>();
        for (var field : Roles.class.getFields()) {
            if (field.getType() == String.class
                    && Modifier.isStatic(field.getModifiers())
                    && Modifier.isFinal(field.getModifiers())
                    && !field.getName().startsWith("AUTH_")
                    && !field.getName().equals("ROLE_PREFIX")) {
                try {
                    codes.add((String) field.get(null));
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        codes.addAll(DefaultRoleCatalog.definitions().stream()
                .map(DefaultRoleCatalog.RoleDefinition::code)
                .collect(Collectors.toSet()));
        return Set.copyOf(codes);
    }

    /** True when the caller holds at least one role and none of them is built-in. */
    public static boolean onlyCreatedRoles(AuthenticatedUser caller) {
        Set<String> roles = caller.roles();
        return !roles.isEmpty() && roles.stream().noneMatch(BUILT_IN_ROLE_CODES::contains);
    }

    /**
     * The same test on a Spring {@link org.springframework.security.core.Authentication}, for {@code @PreAuthorize}
     * expressions ({@code T(com.courier.shared.security.CreatedRoles).onlyCreatedRoles(authentication)}): true when it
     * carries at least one {@code ROLE_*} authority and none of them, prefix stripped, is a built-in role code.
     */
    public static boolean onlyCreatedRoles(org.springframework.security.core.Authentication authentication) {
        if (authentication == null) {
            return false;
        }
        Set<String> roles = authentication.getAuthorities().stream()
                .map(org.springframework.security.core.GrantedAuthority::getAuthority)
                .filter(a -> a != null && a.startsWith(Roles.ROLE_PREFIX))
                .map(a -> a.substring(Roles.ROLE_PREFIX.length()))
                .collect(Collectors.toSet());
        return !roles.isEmpty() && roles.stream().noneMatch(BUILT_IN_ROLE_CODES::contains);
    }
}
