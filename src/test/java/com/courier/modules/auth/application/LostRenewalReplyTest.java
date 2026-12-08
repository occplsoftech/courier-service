package com.courier.modules.auth.application;

import com.courier.modules.auth.application.port.CompanyDirectoryPort;
import com.courier.modules.auth.application.port.UserCompanyRolesPort;
import com.courier.modules.auth.application.port.UserPermissionsPort;
import com.courier.modules.auth.domain.RefreshToken;
import com.courier.modules.auth.domain.RefreshTokenRepository;
import com.courier.modules.auth.domain.Role;
import com.courier.modules.auth.domain.User;
import com.courier.modules.auth.domain.UserSession;
import com.courier.modules.auth.domain.UserStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.exception.UnauthorizedException;
import com.courier.shared.security.JwtProperties;
import com.courier.shared.security.JwtTokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The server renewed the token but the phone never got the reply (weak signal), so it asks again with the old one.
 * Real signed tokens over an in-memory table.
 */
class LostRenewalReplyTest {

    private static final String PHONE = "Dart/3.9 (dart:io)";
    private static final Duration TTL = Duration.ofDays(30);

    private final List<RefreshToken> rows = new ArrayList<>();
    private final RefreshTokenRepository repository = mock(RefreshTokenRepository.class);
    private TokenIssuer issuer;
    private User user;
    private UserSession session;
    private String first;

    @BeforeEach
    void setUp() {
        JwtProperties jwt = new JwtProperties();
        jwt.setSecret("test-secret-key-that-is-long-enough-32b!");
        jwt.setIssuer("courier-management");
        jwt.setAccessTokenTtl(Duration.ofMinutes(15));
        jwt.setRefreshTokenTtl(Duration.ofDays(7));
        jwt.setClockSkew(Duration.ofSeconds(30));
        JwtTokenProvider provider = new JwtTokenProvider(jwt);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(provider, "init");

        when(repository.save(any())).thenAnswer(i -> {
            if (!rows.contains(i.<RefreshToken>getArgument(0))) rows.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(repository.findByTokenHash(anyString())).thenAnswer(i ->
                rows.stream().filter(r -> r.getTokenHash().equals(i.getArgument(0))).findFirst());
        when(repository.findByFamilyIdAndJti(any(), any())).thenAnswer(i -> rows.stream()
                .filter(r -> r.getFamilyId().equals(i.getArgument(0)) && r.getJti().equals(i.getArgument(1))).findFirst());

        issuer = new TokenIssuer(provider, repository, mock(AuditService.class), mock(CompanyDirectoryPort.class),
                mock(UserPermissionsPort.class), mock(UserCompanyRolesPort.class));
        user = User.builder().email("rider@acme.test").status(UserStatus.ACTIVE).roles(EnumSet.of(Role.OPERATOR)).build();
        user.setCompanyId(UUID.randomUUID());
        session = UserSession.builder().userId(user.getId()).lastSeenAt(Instant.now())
                .expiresAt(Instant.now().plus(TTL)).build();
        first = issuer.issueForNewSession(user, session, TTL, "10.0.0.1", PHONE).refreshToken();
    }

    private TokenIssuer.TokenPair renew(String token, String userAgent) {
        TokenIssuer.RotationResult rotation = issuer.rotate(token, "10.0.0.1", userAgent);
        return issuer.completeRotation(user, session, rotation, TTL, "10.0.0.1", userAgent);
    }

    private void renewedAgo(Duration ago) {
        rows.get(0).setRevokedAt(Instant.now().minus(ago));
    }

    @Test
    @DisplayName("asking again gets the same next token, so the rider stays signed in")
    void askingAgainGetsTheSameToken() {
        String lost = renew(first, PHONE).refreshToken();
        renewedAgo(Duration.ofMinutes(9));

        TokenIssuer.TokenPair again = renew(first, PHONE);

        assertThat(again.refreshToken()).isEqualTo(lost);
        assertThat(again.accessToken()).isNotBlank();
        assertThat(rows).as("no second branch of the chain").hasSize(2);
        assertThat(renew(again.refreshToken(), PHONE).refreshToken()).isNotEqualTo(lost);
    }

    @Test
    @DisplayName("once the next token was used, the old one is a replay")
    void usedSuccessorIsReplay() {
        renew(renew(first, PHONE).refreshToken(), PHONE);
        renewedAgo(Duration.ofMinutes(5));

        assertThatThrownBy(() -> renew(first, PHONE)).isInstanceOf(UnauthorizedException.class);
        verify(repository).revokeFamily(any(), anyString(), any());
    }

    @Test
    @DisplayName("too late is a replay")
    void tooLate() {
        renew(first, PHONE);
        renewedAgo(Duration.ofMinutes(11));

        assertThatThrownBy(() -> renew(first, PHONE)).isInstanceOf(UnauthorizedException.class);
        verify(repository).revokeFamily(any(), anyString(), any());
    }

    @Test
    @DisplayName("another kind of client asking again is a replay")
    void otherClient() {
        renew(first, PHONE);
        renewedAgo(Duration.ofMinutes(5));

        assertThatThrownBy(() -> renew(first, "curl/8")).isInstanceOf(UnauthorizedException.class);
        verify(repository).revokeFamily(any(), anyString(), any());
    }

    @Test
    @DisplayName("a signed-out session does not come back")
    void signedOut() {
        renew(first, PHONE);
        rows.get(1).revoke(RefreshToken.RevokeReason.LOGOUT);

        assertThatThrownBy(() -> renew(first, PHONE)).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    @DisplayName("a next token that cannot be rebuilt (other lifetime or key) is refused, the session is left alone")
    void cannotRebuild() {
        renew(first, PHONE);
        rows.get(1).setExpiresAt(rows.get(1).getExpiresAt().minus(Duration.ofDays(1)));

        assertThatThrownBy(() -> renew(first, PHONE)).isInstanceOf(UnauthorizedException.class);
        verify(repository, never()).revokeFamily(any(), anyString(), any());
    }
}
