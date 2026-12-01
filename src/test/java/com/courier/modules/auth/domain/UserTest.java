package com.courier.modules.auth.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class UserTest {

    private User user() {
        return User.builder()
                .email("ops@acme.test")
                .passwordHash("hash")
                .status(UserStatus.ACTIVE)
                .build();
    }

    @Test
    @DisplayName("locks once the failure threshold is reached")
    void locksAtThreshold() {
        User user = user();
        for (int i = 0; i < 4; i++) {
            user.registerFailedAttempt(5, Duration.ofMinutes(15));
            assertThat(user.isTemporarilyLocked()).isFalse();
        }
        user.registerFailedAttempt(5, Duration.ofMinutes(15));

        assertThat(user.isTemporarilyLocked()).isTrue();
        assertThat(user.getFailedAttempts()).isEqualTo(5);
    }

    @Test
    @DisplayName("a lapsed lock reports unlocked without any job running")
    void lockSelfClears() {
        User user = user();
        user.setLockedUntil(Instant.now().minusSeconds(1));

        // This is what makes the lock self-clearing: no scheduler is involved.
        assertThat(user.isTemporarilyLocked()).isFalse();
    }

    @Test
    @DisplayName("after a lock runs out, one more wrong password starts a new count instead of locking again")
    void lapsedLockRestartsCount() {
        User user = user();
        for (int i = 0; i < 5; i++) user.registerFailedAttempt(5, Duration.ofMinutes(15));
        user.setLockedUntil(Instant.now().minusSeconds(1));

        user.registerFailedAttempt(5, Duration.ofMinutes(15));

        assertThat(user.isTemporarilyLocked()).isFalse();
        assertThat(user.getFailedAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("a successful login clears the counters")
    void successResetsCounters() {
        User user = user();
        user.registerFailedAttempt(5, Duration.ofMinutes(15));
        user.registerFailedAttempt(5, Duration.ofMinutes(15));

        user.registerSuccessfulLogin("10.0.0.1");

        assertThat(user.getFailedAttempts()).isZero();
        assertThat(user.getLockedUntil()).isNull();
        assertThat(user.getLastLoginIp()).isEqualTo("10.0.0.1");
        assertThat(user.getLastLoginAt()).isNotNull();
    }

    @Test
    @DisplayName("password expiry is disabled when max age is zero")
    void expiryDisabledByDefault() {
        User user = user();
        user.setPasswordChangedAt(Instant.now().minus(Duration.ofDays(3650)));

        assertThat(user.isPasswordExpired(Duration.ZERO)).isFalse();
        assertThat(user.isPasswordExpired(null)).isFalse();
    }

    @Test
    @DisplayName("password expires once older than the configured age")
    void expiresWhenConfigured() {
        User user = user();
        user.setPasswordChangedAt(Instant.now().minus(Duration.ofDays(100)));

        assertThat(user.isPasswordExpired(Duration.ofDays(90))).isTrue();
        assertThat(user.isPasswordExpired(Duration.ofDays(365))).isFalse();
    }

    @Test
    @DisplayName("verifying the email promotes a PENDING account to ACTIVE")
    void verificationActivates() {
        User user = user();
        user.setStatus(UserStatus.PENDING);

        user.markEmailVerified();

        assertThat(user.isEmailVerified()).isTrue();
        assertThat(user.getEmailVerifiedAt()).isNotNull();
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
    }

    @Test
    @DisplayName("email is normalised to lowercase")
    void emailNormalisation() {
        assertThat(User.normaliseEmail("  OPS@Acme.TEST ")).isEqualTo("ops@acme.test");
        assertThat(User.normaliseEmail(null)).isNull();
    }

    @Test
    @DisplayName("DISABLED and LOCKED both count as disabled for sign-in")
    void disabledStates() {
        User user = user();
        user.setStatus(UserStatus.DISABLED);
        assertThat(user.isDisabled()).isTrue();

        user.setStatus(UserStatus.LOCKED);
        assertThat(user.isDisabled()).isTrue();

        user.setStatus(UserStatus.ACTIVE);
        assertThat(user.isDisabled()).isFalse();
    }

    @Test
    @DisplayName("login as branch: a manager found through either role table is loaded, oldest first")
    void branchManagersFromEitherRoleTable() {
        UserRepository repo = org.mockito.Mockito.mock(UserRepository.class);
        java.util.UUID company = java.util.UUID.randomUUID(), branch = java.util.UUID.randomUUID();
        User first = user(), second = user();
        first.setId(java.util.UUID.randomUUID());
        second.setId(java.util.UUID.randomUUID());
        org.mockito.Mockito.when(repo.findByCompanyIdAndBranchIdAndRoleAndStatus(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenCallRealMethod();
        org.mockito.Mockito.when(repo.findBranchUserIdsWithRole(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq("BRANCH_MANAGER"), org.mockito.ArgumentMatchers.eq("ACTIVE")))
                .thenReturn(java.util.List.of(com.courier.shared.domain.TimeOrderedUuid.toBytes(first.getId()),
                        com.courier.shared.domain.TimeOrderedUuid.toBytes(second.getId())));
        org.mockito.Mockito.when(repo.findById(first.getId())).thenReturn(java.util.Optional.of(first));
        org.mockito.Mockito.when(repo.findById(second.getId())).thenReturn(java.util.Optional.of(second));

        assertThat(repo.findByCompanyIdAndBranchIdAndRoleAndStatus(company, branch, Role.BRANCH_MANAGER, UserStatus.ACTIVE))
                .containsExactly(first, second);
    }
}
