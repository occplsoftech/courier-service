package com.courier.shared.security;

import com.courier.modules.company.domain.DefaultRoleCatalog;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CreatedRolesTest {

    private static AuthenticatedUser user(String... roles) {
        return new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "u@x.test", Set.of(roles), "jti");
    }

    @Test
    void createdRoleAloneIsCreatedOnly() {
        assertThat(CreatedRoles.onlyCreatedRoles(user("JYOTI_ROLE"))).isTrue();
    }

    @Test
    void createdRoleWithBuiltInIsNotCreatedOnly() {
        assertThat(CreatedRoles.onlyCreatedRoles(user("JYOTI_ROLE", Roles.BRANCH_MANAGER))).isFalse();
    }

    @Test
    void builtInRolesAreNotCreatedOnly() {
        assertThat(CreatedRoles.onlyCreatedRoles(user(DefaultRoleCatalog.BOOKING_OPERATOR))).isFalse();
        assertThat(CreatedRoles.onlyCreatedRoles(user(Roles.COMPANY_ADMIN))).isFalse();
    }

    @Test
    void noRolesIsNotCreatedOnly() {
        assertThat(CreatedRoles.onlyCreatedRoles(user())).isFalse();
    }

    @Test
    void builtInCodesCoverCatalogAndRoles() {
        DefaultRoleCatalog.definitions().forEach(d ->
                assertThat(CreatedRoles.BUILT_IN_ROLE_CODES).contains(d.code()));
        assertThat(CreatedRoles.BUILT_IN_ROLE_CODES).contains(Roles.SUPER_ADMIN, Roles.PLATFORM_ADMIN,
                Roles.OPERATOR, Roles.DRIVER, Roles.DELIVERY_PERSON, Roles.CUSTOMER);
    }
}
