package com.courier.modules.master.application;

import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.ServiceNetwork;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Logs who asked for a delivery PIN code we do not serve, for the monthly demand report: once per asker, day, PIN code, area
 * and product, so pricing the same shipment ten times counts once. Runs in its own transaction and never fails the caller.
 */
@Slf4j
@Component
public class PincodeDemandLog {

    /** Token ids of the two callers that are not a signed-in person. */
    public static final String WEBSITE_TOKEN = "public-rates";
    private static final String PARTNER_API_TOKEN = "partner-api";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final EntityManager em;
    private final TransactionTemplate newTx;

    public PincodeDemandLog(EntityManager em, PlatformTransactionManager txManager) {
        this.em = em;
        this.newTx = new TransactionTemplate(txManager);
        this.newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    record Asker(String source, String key, UUID userId) {
    }

    /** {@code areaId}, {@code product} (any), {@code customerId} and {@code branchId} may be null. */
    public void missed(String pincode, UUID areaId, ServiceNetwork product, UUID customerId, UUID branchId) {
        try {
            String code = pincode == null ? "" : pincode.trim();
            UUID companyId = CompanyContext.getCompanyId().orElse(null);
            Asker asker = asker(SecurityUtils.getCurrentUser().orElse(null), customerId);
            if (!code.matches("[1-9][0-9]{5}") || asker == null || companyId == null
                    || GlobalMasters.PLATFORM_COMPANY_ID.equals(companyId)) {
                return;
            }
            newTx.executeWithoutResult(s -> write(companyId, code, areaId, product, customerId, branchId, asker));
        } catch (RuntimeException e) {
            log.warn("Could not log demand for PIN code {}", pincode, e);
        }
    }

    /** The customer the shipment is for, else the person asking. Null when nobody is known. */
    static Asker asker(AuthenticatedUser user, UUID customerId) {
        String token = user == null ? null : user.tokenId();
        if (WEBSITE_TOKEN.equals(token)) {
            return new Asker("WEBSITE", "V" + user.userId(), null);
        }
        boolean api = PARTNER_API_TOKEN.equals(token);
        String source = api ? "API" : user != null && user.hasRole(Roles.CUSTOMER) ? "PORTAL" : "STAFF";
        // For the API the principal is the access key, not a user.
        UUID userId = user == null || api ? null : user.userId();
        if (customerId != null) {
            return new Asker(source, "C" + customerId, userId);
        }
        return user == null ? null : new Asker(source, "U" + user.userId(), userId);
    }

    private void write(UUID companyId, String code, UUID areaId, ServiceNetwork product, UUID customerId, UUID branchId, Asker asker) {
        LocalDate today = LocalDate.now(INDIA);
        // One booking is asked twice: when the area is picked (no customer yet) and when it is priced (with the customer).
        // It is the customer's request, so the clerk's own row gives way to it.
        if (asker.userId() != null && customerId != null) {
            sameUser("DELETE FROM pincode_demand_hits", "IS NULL", companyId, today, code, asker.userId()).executeUpdate();
        } else if (asker.userId() != null && ((Number) sameUser("SELECT COUNT(*) FROM pincode_demand_hits", "IS NOT NULL",
                companyId, today, code, asker.userId()).getSingleResult()).intValue() > 0) {
            return;
        }
        em.createNativeQuery("""
                        INSERT IGNORE INTO pincode_demand_hits (id, company_id, asked_on, pincode, area_key, product, source,
                                                                asker_key, customer_id, user_id, branch_id, created_at)
                        VALUES (:id, :company, :day, :pin, :area, :product, :source,
                                :asker, UNHEX(NULLIF(:customer, '')), UNHEX(NULLIF(:user, '')), UNHEX(NULLIF(:branch, '')),
                                CURRENT_TIMESTAMP(6))""")
                .setParameter("id", TimeOrderedUuid.toBytes(TimeOrderedUuid.generate()))
                .setParameter("company", TimeOrderedUuid.toBytes(companyId))
                .setParameter("day", today).setParameter("pin", code)
                .setParameter("area", areaId == null ? "" : areaId.toString())
                .setParameter("product", product == null ? "ANY" : product.name())
                .setParameter("source", asker.source()).setParameter("asker", asker.key())
                .setParameter("customer", hex(customerId))
                .setParameter("user", hex(asker.userId()))
                .setParameter("branch", hex(branchId))
                .executeUpdate();
    }

    private Query sameUser(String verb, String customer, UUID companyId, LocalDate day, String code, UUID userId) {
        return em.createNativeQuery(verb + " WHERE company_id = :company AND asked_on = :day AND pincode = :pin"
                        + " AND user_id = :user AND customer_id " + customer)
                .setParameter("company", TimeOrderedUuid.toBytes(companyId)).setParameter("day", day)
                .setParameter("pin", code).setParameter("user", TimeOrderedUuid.toBytes(userId));
    }

    private static String hex(UUID id) {
        return id == null ? "" : id.toString().replace("-", "");
    }
}
