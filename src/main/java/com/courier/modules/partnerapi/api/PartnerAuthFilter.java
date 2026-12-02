package com.courier.modules.partnerapi.api;

import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.partnerapi.application.PartnerCaller;
import com.courier.modules.partnerapi.application.PartnerSignature;
import com.courier.modules.partnerapi.domain.PartnerApiKey;
import com.courier.modules.partnerapi.domain.PartnerApiKeyRepository;
import com.courier.modules.partnerapi.domain.PartnerApiSettingsRepository;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.security.AuthenticatedUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

/**
 * Signs in a partner API call (/api/partner/**): no login and no token, only the access key and an HMAC signature made
 * with the secret (see {@link PartnerSignature}). Headers: {@code X-Access-Key}, {@code X-Timestamp} (Unix seconds),
 * {@code X-Signature}. On success the call runs as the business customer's API (a narrow identity that can only book and
 * read shipments), so the company scoping that follows binds their company; anything else gets 401 here.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PartnerAuthFilter extends OncePerRequestFilter {

    public static final String PREFIX = "/api/partner/";
    /** Requests bigger than this are refused before they are read: a bulk booking of 100 is far below it. */
    private static final int MAX_BODY = 2 * 1024 * 1024;
    /** The API identity's permissions: booking and reading shipments. */
    private static final Set<String> PERMISSIONS = Set.of("SHIPMENT_CREATE", "SHIPMENT_READ");
    /**
     * Its role: company admin, because booking reads the pickup hub as a branch, which a non-admin may only see when a user
     * record places them there (the API key has no user record). This is safe because the identity exists only inside a
     * /api/partner/** call, and those calls reach only PartnerApiController, whose service checks every shipment, pincode
     * and rate against the key's own business customer. Never add an endpoint under /api/partner/ that does anything else.
     */
    private static final Set<String> ROLES = Set.of(com.courier.shared.security.Roles.COMPANY_ADMIN);

    private final PartnerApiKeyRepository keys;
    private final PartnerApiSettingsRepository settings;
    private final CustomerPortalLookup customers;
    private final TransactionTemplate tx;
    private final ObjectMapper objectMapper;

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        return !request.getRequestURI().startsWith(PREFIX);
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        if (request.getContentLengthLong() > MAX_BODY) {
            fail(request, response, ErrorCode.VALIDATION_FAILED, "The request is too large (at most 2 MB).");
            return;
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) {
            fail(request, response, ErrorCode.VALIDATION_FAILED, "The request is too large (at most 2 MB).");
            return;
        }
        String accessKey = request.getHeader("X-Access-Key");
        String timestamp = request.getHeader("X-Timestamp");
        String signature = request.getHeader("X-Signature");
        if (blank(accessKey) || blank(timestamp) || blank(signature)) {
            fail(request, response, ErrorCode.UNAUTHENTICATED, "Send X-Access-Key, X-Timestamp and X-Signature with every call.");
            return;
        }
        if (!PartnerSignature.fresh(timestamp, Instant.now().getEpochSecond())) {
            fail(request, response, ErrorCode.UNAUTHENTICATED,
                    "X-Timestamp must be the current time in Unix seconds (within 5 minutes of ours). Check your server clock.");
            return;
        }
        PartnerApiKey key = keys.findByAccessKey(accessKey.trim()).filter(PartnerApiKey::isActive).orElse(null);
        String path = request.getRequestURI() + (request.getQueryString() == null ? "" : "?" + request.getQueryString());
        String text = new String(body, StandardCharsets.UTF_8);
        if (key == null || !PartnerSignature.matches(
                PartnerSignature.sign(key.getSecret(), PartnerSignature.stringToSign(timestamp.trim(), request.getMethod(), path, text)),
                signature)) {
            log.info("Partner API: refused {} {} (access key {})", request.getMethod(), request.getRequestURI(),
                    key == null ? "unknown or revoked" : key.getAccessKey());
            fail(request, response, ErrorCode.UNAUTHENTICATED,
                    "The access key is not valid, or the signature does not match. Sign: timestamp \\n METHOD \\n path \\n body.");
            return;
        }
        boolean open = settings.findForCustomer(key.getCompanyId(), key.getCustomerId()).map(s -> s.isEnabled()).orElse(false)
                && customers.findActiveBusinessCustomer(key.getCompanyId(), key.getCustomerId()).isPresent();
        if (!open) {
            fail(request, response, ErrorCode.ACCESS_DENIED, "API access is switched off for this account. Contact OCCPL.");
            return;
        }
        touch(key);

        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext scoped = SecurityContextHolder.createEmptyContext();
        AuthenticatedUser actor = new AuthenticatedUser(key.getId(), key.getCompanyId(), "api:" + key.getName(), ROLES,
                PERMISSIONS, "partner-api");
        scoped.setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, actor.authorities()));
        SecurityContextHolder.setContext(scoped);
        PartnerCaller.set(new PartnerCaller(key.getCompanyId(), key.getCustomerId(), key.getId(), key.getName()));
        try {
            chain.doFilter(new CachedBody(request, body), response);
        } finally {
            PartnerCaller.clear();
            SecurityContextHolder.setContext(previous);
        }
    }

    /** Last used, at most once every five minutes (not a write on every call). */
    private void touch(PartnerApiKey key) {
        Instant now = Instant.now();
        if (key.getLastUsedAt() != null && Duration.between(key.getLastUsedAt(), now).toMinutes() < 5) return;
        try {
            tx.executeWithoutResult(s -> keys.findById(key.getId()).ifPresent(k -> { k.setLastUsedAt(now); keys.save(k); }));
        } catch (RuntimeException e) {
            log.debug("Partner API: last-used not saved: {}", e.getMessage());
        }
    }

    private void fail(HttpServletRequest request, HttpServletResponse response, ErrorCode code, String message) throws IOException {
        response.setStatus(code.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getOutputStream(), ApiResponse.error(code, message, request.getRequestURI()));
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /** The body, read once to check the signature, handed on to the controller. */
    private static final class CachedBody extends HttpServletRequestWrapper {
        private final byte[] body;

        CachedBody(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public boolean isFinished() { return in.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException(); }
                @Override public int read() { return in.read(); }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
