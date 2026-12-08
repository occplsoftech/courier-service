package com.courier.modules.auth.application;

import com.courier.modules.auth.application.port.CompanyDirectoryPort;
import com.courier.modules.auth.application.port.UserCompanyRolesPort;
import com.courier.modules.auth.application.port.UserPermissionsPort;
import com.courier.modules.auth.domain.RefreshToken;
import com.courier.modules.auth.domain.RefreshTokenRepository;
import com.courier.modules.auth.domain.User;
import com.courier.modules.auth.domain.UserSession;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.exception.UnauthorizedException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.security.JwtTokenProvider;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Mints token pairs and enforces refresh-token rotation with replay detection.
 *
 * <p>The rotation contract, which is the security core of this module:
 * <ol>
 *   <li>Every refresh issues a <b>new</b> pair and revokes the presented token,
 *       recording the successor's {@code jti}.</li>
 *   <li>All tokens descended from one login share a {@code familyId}.</li>
 *   <li>Presenting an <b>already-revoked</b> token means it was replayed — either
 *       the attacker is using a stolen copy or the legitimate client is. We cannot
 *       tell which, so the entire family is destroyed and both parties must
 *       re-authenticate.</li>
 * </ol>
 *
 * <p>One exception to point 3, for phones on a weak signal: the reply to a renewal can
 * get lost, and the client then only has the old token. For {@link #LOST_REPLY_WINDOW}
 * the old token is answered with the <b>same</b> successor again, as long as that
 * successor was never used and the same kind of client asks. The chain never branches,
 * so the first use of the successor closes the exception.
 *
 * <p>Point 3 is what bounds the damage of a stolen refresh token: the thief gets at
 * most one use before the theft becomes self-evident and the family dies.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenIssuer {

    private final JwtTokenProvider jwtTokenProvider;
    private final RefreshTokenRepository refreshTokenRepository;
    private final AuditService auditService;
    private final CompanyDirectoryPort companyDirectory;
    private final UserPermissionsPort userPermissionsPort;
    private final UserCompanyRolesPort userCompanyRolesPort;

    /** A freshly minted pair plus the metadata the caller needs to respond. */
    public record TokenPair(String accessToken,
                            String refreshToken,
                            Duration accessTokenTtl,
                            Duration refreshTokenTtl,
                            UUID sessionId) {
    }

    /**
     * Issues the first pair of a new session, starting a fresh rotation family.
     */
    @Transactional
    public TokenPair issueForNewSession(User user,
                                        UserSession session,
                                        Duration refreshTtl,
                                        String ipAddress,
                                        String userAgent) {
        return issue(user, session, UUID.randomUUID(), refreshTtl, ipAddress, userAgent);
    }

    /**
     * Rotates a presented refresh token.
     *
     * @throws UnauthorizedException if the token is unknown, expired, or already
     *         used — the last case additionally destroys the family
     */
    @Transactional
    public RotationResult rotate(String rawRefreshToken, String ipAddress, String userAgent) {
        Claims claims = jwtTokenProvider.parseRefreshToken(rawRefreshToken)
                .orElseThrow(() -> invalidRefresh("signature, type or expiry rejected"));

        String tokenHash = TokenHasher.hash(rawRefreshToken);
        RefreshToken stored = refreshTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> invalidRefresh("no matching refresh token row"));

        if (stored.isRevoked()) {
            RefreshToken unused = undeliveredSuccessor(stored, userAgent, Instant.now());
            if (unused != null) {
                return new RotationResult(stored, UUID.fromString(claims.getSubject()), unused);
            }
            if (isConcurrentRotation(stored, Instant.now())) {
                // Two requests (or two tabs) renewed with the same token at the same moment: the other one already
                // got the successor. Refuse this one, but do not end the user's session over it — the client
                // retries with the newer token it now holds.
                throw invalidRefresh("refresh token already rotated a moment ago (concurrent refresh)");
            }
            // Replay. Cannot distinguish thief from victim, so end the family.
            handleReuse(stored);
            throw invalidRefresh("refresh token replay detected");
        }
        if (stored.isExpired()) {
            stored.revoke("EXPIRED");
            refreshTokenRepository.save(stored);
            throw invalidRefresh("refresh token expired");
        }

        return new RotationResult(stored, UUID.fromString(claims.getSubject()), null);
    }

    /**
     * Completes a rotation: revokes the old row and issues the successor inside the
     * same family, or hands out the existing successor again when its reply was lost.
     */
    @Transactional
    public TokenPair completeRotation(User user,
                                      UserSession session,
                                      RotationResult rotation,
                                      Duration refreshTtl,
                                      String ipAddress,
                                      String userAgent) {

        RefreshToken presented = rotation.storedToken();
        if (rotation.undelivered() != null) {
            return redeliver(user, session, rotation.undelivered(), refreshTtl);
        }

        TokenPair pair = issue(user, session, presented.getFamilyId(), refreshTtl, ipAddress, userAgent);

        // Link old -> new so a later replay can be traced to its successor.
        String successorJti = jwtTokenProvider.parseRefreshToken(pair.refreshToken())
                .map(Claims::getId)
                .orElse(null);
        presented.rotateTo(successorJti);
        refreshTokenRepository.save(presented);

        auditService.record(AuditAction.TOKEN_REFRESHED, "RefreshToken", presented.getId(),
                Map.of("userId", user.getId().toString(),
                        "sessionId", session.getId().toString(),
                        "familyId", presented.getFamilyId().toString()));
        return pair;
    }

    /**
     * The roles a session for {@code user} carries: the legacy JWT-authority {@code Role} enum
     * plus any role granted through Role/Permission Management ({@code user_company_roles}).
     * One definition for normal login and impersonation, so an impersonated session sees
     * exactly the menu the real login would (e.g. a hub account's {@code HUB_MANAGER}).
     */
    public Set<String> effectiveRoles(User user) {
        Set<String> roles = new HashSet<>(user.roleNames());
        roles.addAll(userCompanyRolesPort.resolveRoleCodes(user.getId()));
        return roles;
    }

    private TokenPair issue(User user,
                            UserSession session,
                            UUID familyId,
                            Duration refreshTtl,
                            String ipAddress,
                            String userAgent) {

        // Whole seconds, like the token's own claims: redeliver() works the issue time out again from expiresAt.
        Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String jti = UUID.randomUUID().toString();
        String refreshToken = jwtTokenProvider.generateRefreshToken(user.getId(), user.getCompanyId(), jti, issuedAt);

        RefreshToken row = RefreshToken.builder()
                .userId(user.getId())
                .sessionId(session.getId())
                .familyId(familyId)
                .jti(jti)
                // Only the hash is persisted: a leaked table must not yield live tokens.
                .tokenHash(TokenHasher.hash(refreshToken))
                .expiresAt(issuedAt.plus(refreshTtl))
                .ipAddress(ipAddress)
                .userAgent(userAgent)
                .build();
        refreshTokenRepository.save(row);

        return new TokenPair(accessToken(user), refreshToken,
                jwtTokenProvider.accessTokenTtl(), refreshTtl, session.getId());
    }

    /** The successor the client never received, built again from its row: the table only holds its hash. */
    private TokenPair redeliver(User user, UserSession session, RefreshToken successor, Duration refreshTtl) {
        String refreshToken = jwtTokenProvider.generateRefreshToken(
                user.getId(), user.getCompanyId(), successor.getJti(), successor.getExpiresAt().minus(refreshTtl));
        if (!TokenHasher.matches(refreshToken, successor.getTokenHash())) {
            // Signing key or lifetime changed in between.
            throw invalidRefresh("undelivered successor could not be rebuilt");
        }
        auditService.record(AuditAction.TOKEN_REFRESHED, "RefreshToken", successor.getId(),
                Map.of("userId", user.getId().toString(),
                        "sessionId", session.getId().toString(),
                        "familyId", successor.getFamilyId().toString(),
                        "redelivered", true));
        return new TokenPair(accessToken(user), refreshToken,
                jwtTokenProvider.accessTokenTtl(), refreshTtl, session.getId());
    }

    private String accessToken(User user) {
        CompanyDirectoryPort.CompanyRef company = companyDirectory.findById(user.getCompanyId()).orElse(null);
        // Union: the legacy JWT-authority Role enum (user_roles) plus any role granted
        // through Role/Permission Management (user_company_roles) — see UserCompanyRolesPort.
        Set<String> roles = effectiveRoles(user);
        return jwtTokenProvider.generateAccessToken(
                user.getId(), user.getCompanyId(), user.getEmail(), roles,
                userPermissionsPort.resolveEffectivePermissions(user.getId(), roles),
                user.getBranchId(), user.getHubId(),
                company != null ? company.name() : null, company != null ? company.logo() : null);
    }

    /**
     * Destroys a rotation family after a replay and records it loudly — this is a
     * strong signal of credential theft and should page someone if it recurs.
     */
    private void handleReuse(RefreshToken replayed) {
        int revoked = refreshTokenRepository.revokeFamily(
                replayed.getFamilyId(), RefreshToken.RevokeReason.REUSE_DETECTED, Instant.now());

        log.error("REFRESH TOKEN REPLAY: family {} for user {} revoked ({} token(s)); "
                        + "original token was already revoked at {} with reason {}",
                replayed.getFamilyId(), replayed.getUserId(), revoked,
                replayed.getRevokedAt(), replayed.getRevokedReason());

        auditService.record(AuditAction.REFRESH_TOKEN_REUSE_DETECTED, "RefreshToken", replayed.getId(),
                Map.of("userId", replayed.getUserId().toString(),
                        "familyId", replayed.getFamilyId().toString(),
                        "tokensRevoked", revoked,
                        "originalRevokedReason",
                        Optional.ofNullable(replayed.getRevokedReason()).orElse("unknown")),
                false);
    }

    /** How long an unused successor may be handed out again to a client whose renewal reply was lost. */
    static final Duration LOST_REPLY_WINDOW = Duration.ofMinutes(10);

    /** The successor of a token rotated within {@link #LOST_REPLY_WINDOW} that this client never got to use, or null. */
    private RefreshToken undeliveredSuccessor(RefreshToken rotated, String userAgent, Instant now) {
        if (!RefreshToken.RevokeReason.ROTATED.equals(rotated.getRevokedReason())
                || rotated.getReplacedByJti() == null
                || rotated.getRevokedAt().isBefore(now.minus(LOST_REPLY_WINDOW))) {
            return null;
        }
        return refreshTokenRepository.findByFamilyIdAndJti(rotated.getFamilyId(), rotated.getReplacedByJti())
                .filter(RefreshToken::isUsable)
                .filter(next -> userAgent != null && userAgent.equals(next.getUserAgent()))
                .orElse(null);
    }

    /** How long after a rotation a second use of the same token counts as a harmless concurrent refresh. */
    static final java.time.Duration CONCURRENT_ROTATION_GRACE = java.time.Duration.ofSeconds(60);

    /** Rotated (not logged out, not reuse-revoked) within the grace window: a race between the user's own requests. */
    static boolean isConcurrentRotation(RefreshToken token, Instant now) {
        return RefreshToken.RevokeReason.ROTATED.equals(token.getRevokedReason())
                && token.getRevokedAt() != null
                && !token.getRevokedAt().isBefore(now.minus(CONCURRENT_ROTATION_GRACE));
    }

    private UnauthorizedException invalidRefresh(String internalReason) {
        // The caller always sees the same generic message; the specific cause is
        // logged and audited only, so a probe cannot map out token state.
        log.debug("Refresh rejected: {}", internalReason);
        return new UnauthorizedException(ErrorCode.INVALID_REFRESH_TOKEN,
                "Refresh token is invalid or has already been used");
    }

    /**
     * The validated row plus the subject extracted from the token. {@code undelivered} is set when the row was
     * already rotated and its unused successor is to be handed out again.
     */
    public record RotationResult(RefreshToken storedToken, UUID userId, RefreshToken undelivered) {
    }
}
