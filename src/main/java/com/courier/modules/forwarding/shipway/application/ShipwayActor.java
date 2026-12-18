package com.courier.modules.forwarding.shipway.application;

import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Runs an automatic Shipway update as "Shipway": inside the shipment's company, with a company-admin actor whose user id is
 * {@link #SHIPWAY_USER_ID}, so the normal shipment methods (and their history and audit) can be used by the background job.
 * The caller's own context is put back afterwards, also when the action throws.
 */
public final class ShipwayActor {

    /** Not a real user: the id every automatic Shipway change is recorded under. */
    public static final UUID SHIPWAY_USER_ID = UUID.fromString("00000000-0000-0000-0000-00000000a5a7");
    public static final String EMAIL = "shipway@system";

    /** Permission codes the shipment methods it uses check besides the role: ShipmentService.getById needs
     *  SHIPMENT_READ (a real company admin gets it in their token; without it every update was refused). */
    static final Set<String> PERMISSIONS = Set.of("SHIPMENT_READ");

    private ShipwayActor() {
    }

    public static <T> T run(UUID companyId, Supplier<T> action) {
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext scoped = SecurityContextHolder.createEmptyContext();
        AuthenticatedUser actor = new AuthenticatedUser(SHIPWAY_USER_ID, companyId, EMAIL, Set.of(Roles.COMPANY_ADMIN),
                PERMISSIONS, "shipway");
        scoped.setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, actor.authorities()));
        SecurityContextHolder.setContext(scoped);
        try {
            return CompanyContext.runAs(companyId, action);
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
