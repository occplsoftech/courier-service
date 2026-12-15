package com.courier.modules.auth.application;

import com.courier.modules.auth.domain.Role;
import com.courier.modules.auth.domain.User;
import com.courier.modules.auth.domain.UserRepository;
import com.courier.modules.auth.domain.UserStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerPortalAccountEmailTest {

    private final UserRepository users = mock(UserRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final CustomerPortalAccountService service =
            new CustomerPortalAccountService(users, mock(SessionService.class), audit,
                    mock(org.springframework.security.crypto.password.PasswordEncoder.class), mock(PasswordPolicy.class));
    private final UUID company = UUID.randomUUID();
    private final UUID customer = UUID.randomUUID();

    private User account(String email) {
        User u = User.builder().email(email).passwordHash("x").status(UserStatus.ACTIVE)
                .roles(EnumSet.of(Role.CUSTOMER)).customerId(customer).build();
        when(users.findByCustomerIdWithinCompany(customer, company)).thenReturn(Optional.of(u));
        return u;
    }

    @Test
    @DisplayName("the portal login takes the customer's new email, lowercased; the password stays")
    void followsNewEmail() {
        User u = account("old@priya.test");
        when(users.findByEmailWithinCompany("new@priya.test", company)).thenReturn(Optional.empty());

        assertThat(service.changeEmail(company, customer, " New@Priya.test ")).get()
                .extracting(CustomerPortalAccountService.CustomerPortalAccount::email).isEqualTo("new@priya.test");
        assertThat(u.getEmail()).isEqualTo("new@priya.test");
        assertThat(u.getPasswordHash()).isEqualTo("x");
        verify(users).save(u);
        verify(audit).record(eq(AuditAction.USER_UPDATED), eq("User"), any(), any());
    }

    @Test
    @DisplayName("no account, a blank email or the same email: nothing changes")
    void noChange() {
        when(users.findByCustomerIdWithinCompany(customer, company)).thenReturn(Optional.empty());
        assertThat(service.changeEmail(company, customer, "a@b.test")).isEmpty();

        User u = account("same@viwa.test");
        service.changeEmail(company, customer, "SAME@viwa.test");
        service.changeEmail(company, customer, "  ");
        service.changeEmail(company, customer, null);
        assertThat(u.getEmail()).isEqualTo("same@viwa.test");
        verify(users, never()).save(any());
    }

    @Test
    @DisplayName("an email another account of the company signs in with is refused")
    void takenEmailRefused() {
        User u = account("old@viwa.test");
        when(users.findByEmailWithinCompany(anyString(), eq(company))).thenReturn(Optional.of(User.builder().email("admin@occpl.test").build()));

        assertThatThrownBy(() -> service.changeEmail(company, customer, "admin@occpl.test"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already signs in");
        assertThat(u.getEmail()).isEqualTo("old@viwa.test");
        verify(users, never()).save(any());
    }

    @Test
    @DisplayName("a disabled account is enabled again with the same password; an active one is left alone")
    void enableAgain() {
        User u = account("priya@priya.test");
        u.setStatus(UserStatus.DISABLED);

        assertThat(service.enable(company, customer).status()).isEqualTo("ACTIVE");
        assertThat(u.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(u.getPasswordHash()).isEqualTo("x");
        verify(audit).record(eq(AuditAction.USER_ACTIVATED), eq("User"), any(), any());

        service.enable(company, customer);
        verify(users, org.mockito.Mockito.times(1)).save(u);
    }

    @Test
    @DisplayName("enabling a customer with no portal account is not found")
    void enableWithoutAccount() {
        when(users.findByCustomerIdWithinCompany(customer, company)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.enable(company, customer))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }
}
