package com.courier.modules.push.application;

import com.courier.modules.push.domain.DevicePlatform;
import com.courier.modules.push.domain.UserDeviceTokenRepository;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The signed-in user's own push tokens: register after login (or on token refresh), remove on logout. */
@Service
@RequiredArgsConstructor
public class DeviceTokenService {

    static final int MAX_TOKEN = 512;
    static final int MAX_APP = 40;

    private final UserDeviceTokenRepository repository;

    /**
     * Saves the token for the caller. A token already known (this phone, signed in before as someone else, or in
     * another company) moves to the caller; registering the same token again only refreshes {@code last_seen_at}.
     */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public void register(String token, DevicePlatform platform, String app) {
        AuthenticatedUser me = SecurityUtils.requireCurrentUser();
        if (me.companyId() == null) {
            throw new BusinessRuleException("Push notifications are for company users.");
        }
        String t = clean(token);
        String a = app == null || app.isBlank() ? null : app.trim();
        if (a != null && a.length() > MAX_APP) {
            a = a.substring(0, MAX_APP);
        }
        repository.upsert(TimeOrderedUuid.toBytes(TimeOrderedUuid.generate()), TimeOrderedUuid.toBytes(me.companyId()),
                TimeOrderedUuid.toBytes(me.userId()), t, (platform == null ? DevicePlatform.ANDROID : platform).name(), a,
                now());
    }

    /** Logout: forgets the token if it is the caller's. Unknown tokens are ignored (idempotent). */
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public void unregister(String token) {
        AuthenticatedUser me = SecurityUtils.requireCurrentUser();
        repository.softDeleteOwn(clean(token), TimeOrderedUuid.toBytes(me.userId()), now());
    }

    /** Tokens of one user, for the push listeners (no request context needed). */
    @Transactional(readOnly = true)
    public List<String> tokensOf(UUID companyId, UUID userId) {
        return repository.findTokens(companyId, userId);
    }

    /** FCM rejected the token for good. */
    @Transactional
    public void forget(String token) {
        repository.softDeleteInvalid(token, now());
    }

    private Timestamp now() {
        return Timestamp.from(Instant.now());
    }

    private static String clean(String token) {
        String t = token == null ? "" : token.trim();
        if (t.isEmpty()) {
            throw new BusinessRuleException("A device token is required.");
        }
        if (t.length() > MAX_TOKEN || !t.chars().allMatch(c -> c > 32 && c < 127)) {
            throw new BusinessRuleException("That is not a valid device token.");
        }
        return t;
    }
}
