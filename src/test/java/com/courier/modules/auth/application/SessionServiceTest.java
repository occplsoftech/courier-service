package com.courier.modules.auth.application;

import com.courier.modules.auth.domain.RefreshTokenRepository;
import com.courier.modules.auth.domain.UserSession;
import com.courier.modules.auth.domain.UserSessionRepository;
import com.courier.shared.audit.application.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.CannotCreateTransactionException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The session cap, over an in-memory list of sessions. Real concurrency: {@link SessionServiceConcurrencyIT}. */
class SessionServiceTest {

    private static final UUID USER = UUID.randomUUID();

    private final UserSessionRepository sessions = mock(UserSessionRepository.class);
    private final AuthProperties properties = new AuthProperties();
    private final List<UserSession> rows = new ArrayList<>();
    private SessionService service;

    @BeforeEach
    void setUp() {
        properties.setMaxConcurrentSessions(5);
        service = new SessionService(sessions, mock(RefreshTokenRepository.class), properties, mock(AuditService.class));
        ReflectionTestUtils.setField(service, "self", service);

        when(sessions.save(any())).thenAnswer(i -> {
            UserSession s = i.getArgument(0);
            if (!rows.contains(s)) {
                rows.add(s);
            }
            return s;
        });
        when(sessions.findById(any())).thenAnswer(i ->
                rows.stream().filter(s -> s.getId().equals(i.getArgument(0))).findFirst());
        when(sessions.findActiveByUserId(eq(USER), any())).thenAnswer(i -> active());
    }

    private List<UserSession> active() {
        return rows.stream().filter(UserSession::isActive).sorted(Comparator.comparing(UserSession::getLastSeenAt)).toList();
    }

    private UserSession signedInMinutesAgo(int minutes) {
        UserSession s = UserSession.builder().userId(USER).lastSeenAt(Instant.now().minus(Duration.ofMinutes(minutes)))
                .expiresAt(Instant.now().plus(Duration.ofDays(1))).build();
        rows.add(s);
        return s;
    }

    private UserSession signIn() {
        return service.openSession(USER, Duration.ofDays(1), false,
                SessionService.DeviceInfo.of("d", "Phone", "127.0.0.1", "junit"));
    }

    @Test
    @DisplayName("under the cap nobody is signed out")
    void underTheCap() {
        for (int i = 1; i <= 4; i++) signedInMinutesAgo(i);

        signIn();

        assertThat(active()).hasSize(5);
    }

    @Test
    @DisplayName("over the cap the least recently seen devices go, and the new one stays")
    void overTheCap() {
        UserSession oldest = signedInMinutesAgo(60);
        UserSession second = signedInMinutesAgo(50);
        for (int i = 1; i <= 4; i++) signedInMinutesAgo(i);

        UserSession opened = signIn();

        assertThat(active()).hasSize(5).contains(opened).doesNotContain(oldest, second);
    }

    @Test
    @DisplayName("a session saved by another sign-in at the same moment is counted too")
    void countsAfterSaving() {
        UserSession oldest = signedInMinutesAgo(60);
        for (int i = 1; i <= 3; i++) signedInMinutesAgo(i);
        // The other sign-in commits while ours is being saved: counting before the save would miss it.
        doAnswer(i -> {
            UserSession s = i.getArgument(0);
            if (!rows.contains(s)) {
                signedInMinutesAgo(0);
                rows.add(s);
            }
            return s;
        }).when(sessions).save(any());

        signIn();

        assertThat(active()).hasSize(5).doesNotContain(oldest);
    }

    @Test
    @DisplayName("losing the race to sign out an old device does not fail the sign-in, and the next one still goes")
    void lostEvictionRace() {
        UserSession oldest = signedInMinutesAgo(60);
        UserSession second = signedInMinutesAgo(50);
        for (int i = 1; i <= 4; i++) signedInMinutesAgo(i);
        doThrow(new OptimisticLockingFailureException("raced")).when(sessions).findById(oldest.getId());

        UserSession opened = signIn();

        assertThat(opened.isActive()).isTrue();
        assertThat(second.isActive()).isFalse();
    }

    @Test
    @DisplayName("a busy database while trimming does not fail a sign-in that is already saved")
    void trimmingIsBestEffort() {
        when(sessions.findActiveByUserId(eq(USER), any())).thenThrow(new CannotCreateTransactionException("pool empty"));

        assertThat(Optional.of(signIn())).get().extracting(UserSession::isActive).isEqualTo(true);
    }
}
