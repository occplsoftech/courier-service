package com.courier.shared.security;

import com.courier.modules.company.domain.DefaultRoleCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;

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

    private static Authentication auth(String... authorities) {
        return new TestingAuthenticationToken("u", "n/a", authorities);
    }

    @Test
    void authenticationWithOnlyCreatedRoleIsCreatedOnly() {
        assertThat(CreatedRoles.onlyCreatedRoles(auth("ROLE_JYOTI_ROLE", "OPS_BOOKING_CREATE"))).isTrue();
    }

    @Test
    void authenticationWithBuiltInRoleIsNotCreatedOnly() {
        assertThat(CreatedRoles.onlyCreatedRoles(auth("ROLE_JYOTI_ROLE", "ROLE_BOOKING_OPERATOR"))).isFalse();
        assertThat(CreatedRoles.onlyCreatedRoles(auth("ROLE_" + Roles.SUPER_ADMIN))).isFalse();
        assertThat(CreatedRoles.onlyCreatedRoles(auth("ROLE_" + Roles.OPERATOR, "OPS_BOOKING_CREATE"))).isFalse();
    }

    @Test
    void authenticationWithNoRoleIsNotCreatedOnly() {
        assertThat(CreatedRoles.onlyCreatedRoles(auth("OPS_BOOKING_CREATE", "SHIPMENT_READ"))).isFalse();
        assertThat(CreatedRoles.onlyCreatedRoles(auth())).isFalse();
        assertThat(CreatedRoles.onlyCreatedRoles((Authentication) null)).isFalse();
    }

    @Test
    void authenticationMatchesPrincipalVersion() {
        AuthenticatedUser u = user("JYOTI_ROLE");
        Authentication a = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                u, null, u.authorities());
        assertThat(CreatedRoles.onlyCreatedRoles(a)).isEqualTo(CreatedRoles.onlyCreatedRoles(u)).isTrue();
    }
}
