package com.courier.modules.partnerapplication.application;

import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Throttles the public "Join with us" endpoints per caller address: they write to the database and send SMS with no
 * login, so a bot must not be able to loop on them. Same in-memory sliding window as {@code PublicLeadRateLimiter}.
 */
@Component
public class PartnerApplicationLimiter {

    private final ConcurrentHashMap<String, Deque<Instant>> hits = new ConcurrentHashMap<>();

    /**
     * @throws BusinessRuleException ({@link ErrorCode#RATE_LIMIT_EXCEEDED}) when {@code key} already has {@code max}
     *         hits inside {@code window}
     */
    public void check(String key, int max, Duration window) {
        Deque<Instant> recent = hits.computeIfAbsent(key == null ? "unknown" : key, k -> new ConcurrentLinkedDeque<>());
        Instant now = Instant.now();
        recent.removeIf(t -> t.isBefore(now.minus(window)));
        if (recent.size() >= max) {
            throw new BusinessRuleException(ErrorCode.RATE_LIMIT_EXCEEDED, "Too many requests. Please try again later.");
        }
        recent.addLast(now);
    }
}
