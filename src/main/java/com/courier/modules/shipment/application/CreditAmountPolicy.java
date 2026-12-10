package com.courier.modules.shipment.application;

import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Credit (To Be Billed) shipments are billed to a business customer at that customer's own rates, which only the
 * company admin may see (owner, 2026-12-10: "branch login do not show credit shipment any amount"). Every response
 * that carries a shipment's amounts asks {@link #hides(UUID)} with the shipment's payment mode and blanks them for
 * anyone else: branch and hub managers, operators, viewers, riders. The company admin and the platform team see
 * everything; so do background jobs (no signed-in user) and customers on their own portal, which has its own endpoints.
 */
@Component
@RequiredArgsConstructor
public class CreditAmountPolicy {

    private static final Duration CACHE_FOR = Duration.ofMinutes(2);

    private final PaymentModeRepository paymentModes;
    private final ConcurrentHashMap<UUID, Cached> creditModes = new ConcurrentHashMap<>();

    private record Cached(Set<UUID> ids, Instant until) {
    }

    /** True when the signed-in user must not see amounts on a shipment paid by this payment mode. */
    public boolean hides(UUID paymentModeId) {
        if (paymentModeId == null) {
            return false;
        }
        AuthenticatedUser user = SecurityUtils.getCurrentUser().orElse(null);
        if (!restricted(user)) {
            return false;
        }
        return creditModeIds(user.companyId()).contains(paymentModeId);
    }

    /** True when the signed-in user is one whose view of credit shipments is restricted (anyone below company admin). */
    public boolean restrictsCurrentUser() {
        return restricted(SecurityUtils.getCurrentUser().orElse(null));
    }

    /** The company's To Be Billed payment modes (cached briefly: they almost never change). */
    public Set<UUID> creditModeIds(UUID companyId) {
        if (companyId == null) {
            return Set.of();
        }
        Instant now = Instant.now();
        Cached c = creditModes.get(companyId);
        if (c == null || c.until().isBefore(now)) {
            c = new Cached(paymentModes.findByCompanyIdAndRequiresCreditAccountTrue(companyId).stream()
                    .map(PaymentMode::getId).collect(Collectors.toUnmodifiableSet()), now.plus(CACHE_FOR));
            creditModes.put(companyId, c);
        }
        return c.ids();
    }

    private static boolean restricted(AuthenticatedUser user) {
        if (user == null || user.isPlatformTier()) {
            return false;
        }
        return !user.hasRole(Roles.COMPANY_ADMIN) && !user.hasRole(Roles.CUSTOMER);
    }
}
