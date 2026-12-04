package com.courier.modules.customerportal.application;

import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CreditCustomerAmountsTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();

    private final CurrentCustomerResolver resolver = mock(CurrentCustomerResolver.class);
    private final CustomerPortalLookup customers = mock(CustomerPortalLookup.class);
    private final CreditCustomerAmounts amounts = new CreditCustomerAmounts(resolver, customers);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void signIn(String role) {
        AuthenticatedUser user = new AuthenticatedUser(USER, COMPANY, "buyer@shop.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
        when(resolver.require()).thenReturn(new ActingCustomer(COMPANY, USER, CUSTOMER));
    }

    private void mode(CustomerPaymentMode m) {
        when(customers.findActiveBusinessCustomer(COMPANY, CUSTOMER)).thenReturn(Optional.of(Customer.builder().defaultPaymentMode(m).build()));
    }

    @Test
    @DisplayName("a portal customer on Credit sees no amounts, and wallet / invoices are refused")
    void creditCustomerHidesAmounts() {
        signIn("CUSTOMER");
        mode(CustomerPaymentMode.CREDIT);
        assertThat(amounts.hidden()).isTrue();
        assertThatThrownBy(amounts::requireShown).isInstanceOf(ForbiddenException.class).hasMessageContaining("credit accounts");
    }

    @Test
    @DisplayName("a paid (prepaid) customer and staff users see amounts as before")
    void othersSeeAmounts() {
        signIn("CUSTOMER");
        mode(CustomerPaymentMode.PAID);
        assertThat(amounts.hidden()).isFalse();
        amounts.requireShown();

        signIn("COMPANY_ADMIN");
        mode(CustomerPaymentMode.CREDIT);
        assertThat(amounts.hidden()).isFalse();
    }
}
