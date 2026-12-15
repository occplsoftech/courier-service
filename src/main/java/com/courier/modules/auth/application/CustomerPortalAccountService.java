package com.courier.modules.auth.application;

import com.courier.modules.auth.domain.Role;
import com.courier.modules.auth.domain.User;
import com.courier.modules.auth.domain.UserRepository;
import com.courier.modules.auth.domain.UserStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The customer-portal side of {@code users}: which account acts for which business
 * customer (V128 {@code customer_id}). Creation is {@link UserProvisioningService#provisionCustomerPortalUser};
 * this class reads and disables. Authorization of the caller is the calling module's job
 * ({@code customerportal}), like every other cross-module application service here.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerPortalAccountService {

    private final UserRepository userRepository;
    private final SessionService sessionService;
    private final AuditService auditService;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;

    /** The account of one business customer, in any status. */
    @Transactional(readOnly = true)
    public Optional<CustomerPortalAccount> findByCustomer(UUID companyId, UUID customerId) {
        return userRepository.findByCustomerIdWithinCompany(customerId, companyId).map(CustomerPortalAccountService::view);
    }

    /**
     * The customer an authenticated user acts for — only when the account is a customer
     * account that may still be used (ACTIVE; PENDING cannot have signed in). Read fresh from
     * the database on every call, so disabling an account takes effect immediately.
     */
    @Transactional(readOnly = true)
    public Optional<UUID> activeCustomerIdOf(UUID userId, UUID companyId) {
        return userRepository.findByIdWithinCompany(userId, companyId)
                .filter(u -> u.getRoles().contains(Role.CUSTOMER))
                .filter(u -> u.getStatus() == UserStatus.ACTIVE)
                .map(User::getCustomerId);
    }

    /** Disables the customer's account and ends every session it has. */
    @Transactional
    public CustomerPortalAccount disable(UUID companyId, UUID customerId) {
        User user = userRepository.findByCustomerIdWithinCompany(customerId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Customer portal account", customerId));
        if (user.getStatus() != UserStatus.DISABLED) {
            user.setStatus(UserStatus.DISABLED);
            userRepository.save(user);
            sessionService.revokeAllSessions(user.getId(), "CUSTOMER_PORTAL_ACCESS_REVOKED");
            auditService.record(AuditAction.USER_DEACTIVATED, "User", user.getId(),
                    Map.of("customerId", customerId.toString(), "reason", "customer portal access revoked"));
            log.info("Disabled customer portal user {} of customer {}", user.getId(), customerId);
        }
        return view(user);
    }

    /**
     * Turns a disabled account back on: the customer signs in again with the same email and password. Already
     * active: nothing changes. A PENDING account (never activated) also becomes ACTIVE, like a new grant.
     */
    @Transactional
    public CustomerPortalAccount enable(UUID companyId, UUID customerId) {
        User user = userRepository.findByCustomerIdWithinCompany(customerId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Customer portal account", customerId));
        if (user.getStatus() != UserStatus.ACTIVE) {
            String previous = user.getStatus().name();
            user.setStatus(UserStatus.ACTIVE);
            userRepository.save(user);
            auditService.record(AuditAction.USER_ACTIVATED, "User", user.getId(), Map.of("customerId", customerId.toString(),
                    "previousStatus", previous, "reason", "customer portal access enabled again"));
            log.info("Enabled customer portal user {} of customer {} again", user.getId(), customerId);
        }
        return view(user);
    }

    /**
     * Makes the customer's portal login use {@code email} — the customer's current email — so the customer signs in
     * with it. No account, a blank email or the same email: nothing changes. Refused when another account already
     * signs in with that email. The password and open sessions stay as they are.
     *
     * @return the account after the change, when there is one
     */
    @Transactional
    public Optional<CustomerPortalAccount> changeEmail(UUID companyId, UUID customerId, String email) {
        Optional<User> found = userRepository.findByCustomerIdWithinCompany(customerId, companyId);
        if (found.isEmpty() || email == null || email.isBlank()) {
            return found.map(CustomerPortalAccountService::view);
        }
        User user = found.get();
        String next = User.normaliseEmail(email);
        if (next.equals(user.getEmail())) {
            return Optional.of(view(user));
        }
        if (userRepository.findByEmailWithinCompany(next, companyId).isPresent()) {
            throw new BusinessRuleException("The email " + next + " already signs in to another account of this company, so it cannot "
                    + "become this customer's portal login. Use a different email.");
        }
        String previous = user.getEmail();
        user.setEmail(next);
        user.setEmailVerified(false);
        userRepository.save(user);
        auditService.record(AuditAction.USER_UPDATED, "User", user.getId(), Map.of("customerId", customerId.toString(),
                "previousEmail", previous, "email", next, "reason", "customer email changed"));
        log.info("Customer portal user {} of customer {} now signs in as the customer's new email", user.getId(), customerId);
        return Optional.of(view(user));
    }

    /**
     * Sets a new password on the customer's portal account (the company admin hands it over), lifts a wrong-password
     * lock and signs the account out everywhere. A disabled account is refused: enable it first. A PENDING account
     * becomes ACTIVE, since its password is now known.
     */
    @Transactional
    public CustomerPortalAccount resetPassword(UUID companyId, UUID customerId, String rawPassword) {
        User user = userRepository.findByCustomerIdWithinCompany(customerId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Customer portal account", customerId));
        if (user.getStatus() == UserStatus.DISABLED) {
            throw new BusinessRuleException("Portal access is disabled for this customer. Enable access first, then reset the password.");
        }
        passwordPolicy.validate(rawPassword, user.getEmail(), user.getPasswordHash(), passwordEncoder::matches);
        user.changePassword(passwordEncoder.encode(rawPassword));
        user.clearLock();
        if (user.getStatus() == UserStatus.PENDING) {
            user.setStatus(UserStatus.ACTIVE);
        }
        userRepository.save(user);
        sessionService.revokeAllSessions(user.getId(), "CUSTOMER_PORTAL_PASSWORD_RESET");
        auditService.record(AuditAction.USER_PASSWORD_RESET, "User", user.getId(),
                Map.of("customerId", customerId.toString(), "reason", "customer portal password reset by company admin"));
        log.info("Customer portal password reset for user {} of customer {}", user.getId(), customerId);
        return view(user);
    }

    private static CustomerPortalAccount view(User u) {
        return new CustomerPortalAccount(u.getId(), u.getEmail(), u.getStatus().name(), u.getLastLoginAt());
    }

    public record CustomerPortalAccount(UUID userId, String email, String status, Instant lastLoginAt) {
    }
}
