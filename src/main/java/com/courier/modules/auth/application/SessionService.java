package com.courier.modules.auth.application;

import com.courier.modules.auth.domain.RefreshToken;
import com.courier.modules.auth.domain.RefreshTokenRepository;
import com.courier.modules.auth.domain.UserSession;
import com.courier.modules.auth.domain.UserSessionRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.useragent.UserAgentParser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Device and session lifecycle.
 *
 * <p>A session represents a logged-in device and outlives the refresh tokens issued
 * against it: rotation swaps the token but keeps the session, so "your devices"
 * stays stable across a week of refreshes.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionService {

    private final UserSessionRepository sessionRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final AuthProperties properties;
    private final AuditService auditService;

    /**
     * Self-injected proxy, needed only so {@link #enforceSessionCap} can call
     * {@link #revokeSession} <em>through the Spring AOP proxy</em> rather than by
     * plain self-invocation — {@code @Transactional(REQUIRES_NEW)} has no effect on
     * a method called as {@code this.revokeSession(...)} from inside the same class,
     * since there is no proxy in the way to intercept that call.
     *
     * <p>Field injection, not this class's usual constructor injection via
     * {@code @RequiredArgsConstructor}: Lombok does not copy a field's {@code @Lazy}
     * onto the constructor parameter it generates, so a constructor-injected
     * {@code self} here would make Spring reject the circular reference outright at
     * startup instead of deferring it — confirmed by a real boot failure
     * ("Relying upon circular references is discouraged...") getting this wrong the
     * first time.
     */
    @Lazy
    @org.springframework.beans.factory.annotation.Autowired
    private SessionService self;

    /**
     * Opens a session, then signs out the least recently used devices above the cap.
     *
     * <p>Eviction rather than rejection: telling a user "you are logged in on too
     * many devices, go and log one out" is hostile, and an attacker who has
     * credentials is not stopped by it either way.
     *
     * <p><b>Concurrency</b>: the new session is committed first and the cap is applied
     * afterwards, so of several logins racing for one user, whichever commits last
     * counts all of them and brings the total down to the cap (ISSUE-008: counting
     * <em>before</em> creating let 10 concurrent logins land at 9 sessions instead of 5).
     * All of them pick their victims in the same order, so they never evict more than
     * needed either.
     *
     * <p><b>Connections</b>: this method must not be {@code @Transactional}, and must
     * never hold one database connection while it waits for another. An earlier version
     * held a MySQL named lock on a connection of its own around the work, which needed a
     * second one: once as many logins as the pool has connections were in here, each
     * waited for a connection only another of them could give back, and 1,000 delivery
     * persons signing in within a minute took the whole server down.
     */
    public UserSession openSession(UUID userId,
                                   Duration lifetime,
                                   boolean rememberMe,
                                   DeviceInfo device) {
        Instant now = Instant.now();
        UserAgentParser.Parsed agent = UserAgentParser.parse(device.userAgent());
        // The repository's own transaction: committed when save returns.
        UserSession session = sessionRepository.save(UserSession.builder()
                .userId(userId)
                .deviceId(device.deviceId())
                .deviceName(device.deviceName())
                .deviceType(device.deviceType())
                .browser(agent.browser())
                .os(agent.os())
                .ipAddress(device.ipAddress())
                .userAgent(device.userAgent())
                .lastSeenAt(now)
                .expiresAt(now.plus(lifetime))
                .rememberMe(rememberMe)
                .build());

        try {
            enforceSessionCap(userId);
        } catch (DataAccessException | TransactionException e) {
            // The cap is a soft limit, not a security boundary: the next login applies it again.
            log.warn("Session cap not applied for user {} at this login: {}", userId, e.getMessage());
        }
        return session;
    }

    private void enforceSessionCap(UUID userId) {
        int cap = properties.getMaxConcurrentSessions();
        List<UserSession> active = self.listActiveSessions(userId);
        if (active.size() <= cap) {
            return;
        }

        // Least recently seen first. The id settles a tie, so concurrent logins agree on who goes.
        List<UUID> victims = active.stream()
                .sorted(Comparator.comparing(UserSession::getLastSeenAt).thenComparing(UserSession::getId))
                .limit(active.size() - cap)
                .map(UserSession::getId)
                .toList();
        for (UUID victimId : victims) {
            try {
                // Through self, each in its own transaction: two logins for the same user
                // racing to evict the same session is a real scenario (found running a k6
                // load test), and losing that race only means the other one did the job.
                self.revokeSession(victimId, UserSession.class.getSimpleName(), RefreshToken.RevokeReason.SESSION_EVICTED);
                log.info("Evicted session {} for user {} (concurrency cap {} reached)",
                        victimId, userId, cap);
            } catch (ConcurrencyFailureException e) {
                log.info("Session {} for user {} was already evicted by a concurrent login — skipping",
                        victimId, userId);
            }
        }
    }

    @Transactional
    public void touch(UserSession session) {
        session.touch();
        sessionRepository.save(session);
    }

    @Transactional(readOnly = true)
    public Optional<UserSession> findActive(UUID sessionId, UUID userId) {
        return sessionRepository.findByIdAndUserId(sessionId, userId)
                .filter(UserSession::isActive);
    }

    @Transactional(readOnly = true)
    public List<UserSession> listActiveSessions(UUID userId) {
        return sessionRepository.findActiveByUserId(userId, Instant.now());
    }

    /**
     * Revokes one session and every refresh token issued against it.
     *
     * <p>{@code REQUIRES_NEW} so a caller that only wants "best effort, isolated"
     * revocation (see {@link #enforceSessionCap}) can catch a lost optimistic-lock
     * race here without it poisoning their own, separate transaction.
     *
     * <p>Takes an id, not a {@code UserSession} — re-fetches its own copy in this
     * (new) persistence context rather than accepting one the caller may have loaded
     * in a <em>different</em> one. Mutating a caller-owned entity here would make the
     * caller's own persistence context see it as dirty too, once this transaction
     * commits — a second, conflicting flush of the same row from two different
     * transactions, defeating the whole point of {@code REQUIRES_NEW} isolation.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeSession(UUID sessionId, String entityType, String reason) {
        UserSession session = sessionRepository.findById(sessionId).orElse(null);
        if (session == null || !session.isActive()) {
            return; // already revoked (or gone) — someone else's job here is done
        }

        session.revoke(reason);
        sessionRepository.save(session);
        refreshTokenRepository.revokeAllForSession(session.getId(), reason, Instant.now());

        auditService.record(AuditAction.SESSION_REVOKED, entityType, session.getId(),
                Map.of("reason", reason, "userId", session.getUserId().toString()));
    }

    /** "Sign out everywhere" — every device, every token. */
    @Transactional
    public int revokeAllSessions(UUID userId, String reason) {
        Instant now = Instant.now();
        int sessions = sessionRepository.revokeAllForUser(userId, reason, now);
        refreshTokenRepository.revokeAllForUser(userId, reason, now);
        log.info("Revoked {} session(s) for user {} ({})", sessions, userId, reason);
        return sessions;
    }

    /**
     * Used by change-password: the caller keeps working, everyone else is thrown
     * out. If the password was changed because of a suspected compromise, the
     * attacker's sessions die while the legitimate user is not interrupted.
     */
    @Transactional
    public int revokeAllSessionsExcept(UUID userId, UUID keepSessionId, String reason) {
        Instant now = Instant.now();
        int sessions = sessionRepository.revokeAllForUserExcept(userId, keepSessionId, reason, now);
        List<RefreshToken> live = refreshTokenRepository.findByUserIdAndRevokedAtIsNull(userId);
        for (RefreshToken token : live) {
            if (!token.getSessionId().equals(keepSessionId)) {
                token.revoke(reason);
            }
        }
        refreshTokenRepository.saveAll(live);
        return sessions;
    }

    /**
     * Client-reported device details. All fields are untrusted display data — see
     * {@link UserSession#getDeviceId()}.
     */
    public record DeviceInfo(String deviceId,
                             String deviceName,
                             String deviceType,
                             String ipAddress,
                             String userAgent) {

        public static DeviceInfo of(String deviceId, String deviceName, String ip, String userAgent) {
            return new DeviceInfo(deviceId, deviceName, inferType(userAgent), ip, truncate(userAgent));
        }

        /** Coarse classification for the device list; not security-relevant. */
        private static String inferType(String userAgent) {
            if (userAgent == null || userAgent.isBlank()) {
                return "UNKNOWN";
            }
            String ua = userAgent.toLowerCase();
            if (ua.contains("mobile") || ua.contains("android") || ua.contains("iphone")) {
                return "MOBILE";
            }
            if (ua.contains("tablet") || ua.contains("ipad")) {
                return "TABLET";
            }
            if (ua.contains("okhttp") || ua.contains("curl") || ua.contains("postman")
                    || ua.contains("java") || ua.contains("python")) {
                return "API_CLIENT";
            }
            return "DESKTOP";
        }

        private static String truncate(String value) {
            if (value == null) {
                return null;
            }
            return value.length() <= 512 ? value : value.substring(0, 512);
        }
    }
}
