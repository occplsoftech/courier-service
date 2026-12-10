package com.courier.shared.security;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RiderRoleTest {

    private static AuthenticatedUser user(String... roles) {
        return new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "u@x.test", Set.of(roles), "jti");
    }

    @Test
    void deliveryPersonIsRider() {
        assertThat(user(Roles.DELIVERY_PERSON).isRider()).isTrue();
        assertThat(user(Roles.DELIVERY_PERSON, Roles.OPERATOR).isRider()).isTrue();
    }

    @Test
    void deliveryOperatorAloneIsRider() {
        assertThat(user(Roles.DELIVERY_OPERATOR).isRider()).isTrue();
    }

    @Test
    void deliveryOperatorWithOfficeRoleIsNotRider() {
        assertThat(user(Roles.DELIVERY_OPERATOR, Roles.OPERATOR).isRider()).isFalse();
        assertThat(user(Roles.DELIVERY_OPERATOR, Roles.BRANCH_MANAGER).isRider()).isFalse();
        assertThat(user(Roles.DELIVERY_OPERATOR, Roles.COMPANY_ADMIN).isRider()).isFalse();
    }

    @Test
    void officeRolesAreNotRiders() {
        assertThat(user(Roles.OPERATOR).isRider()).isFalse();
        assertThat(user(Roles.BRANCH_MANAGER).isRider()).isFalse();
    }
}
