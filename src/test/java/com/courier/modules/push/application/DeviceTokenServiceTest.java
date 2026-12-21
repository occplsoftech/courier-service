package com.courier.modules.push.application;

import com.courier.modules.push.domain.DevicePlatform;
import com.courier.modules.push.domain.UserDeviceTokenRepository;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.AdditionalMatchers.aryEq;

class DeviceTokenServiceTest {

    private static final UUID ME = UUID.randomUUID();
    private static final UUID COMPANY = UUID.randomUUID();

    private final UserDeviceTokenRepository repository = mock(UserDeviceTokenRepository.class);
    private final DeviceTokenService service = new DeviceTokenService(repository);

    @BeforeEach
    void signIn() {
        AuthenticatedUser p = new AuthenticatedUser(ME, COMPANY, "boy@x.test", Set.of(Roles.DELIVERY_PERSON), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("register upserts the token for the caller and caller's company (moves it from whoever had it)")
    void registerUpsertsForCaller() {
        service.register("  fcm:TOKEN-1  ", DevicePlatform.IOS, "SAARTHI");

        verify(repository).upsert(any(byte[].class), aryEq(TimeOrderedUuid.toBytes(COMPANY)), aryEq(TimeOrderedUuid.toBytes(ME)),
                eq("fcm:TOKEN-1"), eq("IOS"), eq("SAARTHI"), any());
    }

    @Test
    @DisplayName("register without a platform means Android, blank app is null")
    void registerDefaultsPlatform() {
        service.register("tok", null, " ");

        verify(repository).upsert(any(byte[].class), any(byte[].class), any(byte[].class), eq("tok"), eq("ANDROID"),
                isNull(), any());
    }

    @Test
    @DisplayName("a blank or non-ASCII token is refused and nothing is written")
    void registerRefusesBadTokens() {
        assertThatThrownBy(() -> service.register(" ", DevicePlatform.ANDROID, null)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.register("to ken", DevicePlatform.ANDROID, null)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.register("x".repeat(513), DevicePlatform.ANDROID, null))
                .isInstanceOf(BusinessRuleException.class);
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("unregister soft-deletes only the caller's own token")
    void unregisterOwnToken() {
        service.unregister("tok");

        verify(repository).softDeleteOwn(eq("tok"), aryEq(TimeOrderedUuid.toBytes(ME)), any());
    }

    @Test
    @DisplayName("forget soft-deletes a token FCM rejected; tokensOf reads by company and user")
    void forgetAndRead() {
        UUID boy = UUID.randomUUID();
        when(repository.findTokens(COMPANY, boy)).thenReturn(List.of("a", "b"));

        service.forget("dead");

        verify(repository).softDeleteInvalid(eq("dead"), any());
        assertThat(service.tokensOf(COMPANY, boy)).containsExactly("a", "b");
    }
}
