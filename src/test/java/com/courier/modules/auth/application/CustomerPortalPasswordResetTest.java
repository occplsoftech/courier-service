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
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerPortalPasswordResetTest {

    private final UserRepository users = mock(UserRepository.class);
    private final SessionService sessions = mock(SessionService.class);
    private final AuditService audit = mock(AuditService.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final PasswordPolicy policy = mock(PasswordPolicy.class);
    private final CustomerPortalAccountService service =
            new CustomerPortalAccountService(users, sessions, audit, encoder, policy);
    private final UUID company = UUID.randomUUID();
    private final UUID customer = UUID.randomUUID();

    private User account(UserStatus status) {
        User u = User.builder().email("ops@acme.test").passwordHash("old").status(status)
                .roles(EnumSet.of(Role.CUSTOMER)).customerId(customer).build();
        u.setLockedUntil(Instant.now().plusSeconds(600));
        when(users.findByCustomerIdWithinCompany(customer, company)).thenReturn(Optional.of(u));
        when(encoder.encode("N3w!Passw0rd")).thenReturn("new-hash");
        return u;
    }

    @Test
    @DisplayName("sets the new password, lifts the lock, ends every session and records it")
    void resets() {
        User u = account(UserStatus.ACTIVE);

        service.resetPassword(company, customer, "N3w!Passw0rd");

        assertThat(u.getPasswordHash()).isEqualTo("new-hash");
        assertThat(u.isTemporarilyLocked()).isFalse();
        verify(users).save(u);
        verify(sessions).revokeAllSessions(any(), eq("CUSTOMER_PORTAL_PASSWORD_RESET"));
        verify(audit).record(eq(AuditAction.USER_PASSWORD_RESET), eq("User"), any(), any());
    }

    @Test
    @DisplayName("a pending account becomes active; a disabled one is refused untouched")
    void pendingAndDisabled() {
        User pending = account(UserStatus.PENDING);
        service.resetPassword(company, customer, "N3w!Passw0rd");
        assertThat(pending.getStatus()).isEqualTo(UserStatus.ACTIVE);

        User disabled = account(UserStatus.DISABLED);
        assertThatThrownBy(() -> service.resetPassword(company, customer, "N3w!Passw0rd"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Enable access first");
        assertThat(disabled.getPasswordHash()).isEqualTo("old");
    }

    @Test
    @DisplayName("a password that breaks the policy is refused before anything changes")
    void policy() {
        User u = account(UserStatus.ACTIVE);
        doThrow(new BusinessRuleException("too short")).when(policy).validate(eq("abc"), anyString(), any(), any());

        assertThatThrownBy(() -> service.resetPassword(company, customer, "abc")).hasMessageContaining("too short");
        assertThat(u.getPasswordHash()).isEqualTo("old");
        verify(sessions, never()).revokeAllSessions(any(), any());
    }
}
