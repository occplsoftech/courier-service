package com.courier.modules.shipment.application.billing;

import com.courier.modules.shipment.application.ShipmentService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * <b>One time (V309).</b> Fills the billing weight of the bookings saved before it existed: a booking priced from a zone
 * tariff or customer zone card FIXED slab is billed for the slab's upper weight (10 kg in a 0.001–20 kg slab at ₹200 shows
 * 20 kg on the Account MIS and the invoice, owner 2027-01-02). Runs once, in the background after the application starts,
 * and records itself in {@code data_fix_runs}. Changes no amount: {@link ShipmentService#fillBillingWeight} sets the weight
 * when today's rate card prices the booking from a FIXED slab. One booking failing does not stop the rest.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BillingWeightBackfill {

    /** The second run (2027-01-02): the first left out bookings whose amount had been changed by hand, or whose saved
     *  freight differed from today's rate. */
    static final String NAME = "V309_BILLING_WEIGHT_2";
    /** Not a real user: what the fill runs as (company admin, inside each booking's company). */
    static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-0000000b1309");

    private final JdbcTemplate jdbc;
    private final ShipmentService shipments;

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        Thread t = new Thread(this::runOnce, "billing-weight-backfill");
        t.setDaemon(true);
        t.start();
    }

    void runOnce() {
        try {
            Integer done = jdbc.queryForObject("SELECT COUNT(*) FROM data_fix_runs WHERE name = ?", Integer.class, NAME);
            if (done != null && done > 0) {
                return;
            }
            List<Map<String, Object>> rows = jdbc.queryForList("SELECT s.company_id, s.id FROM shipments s "
                    + "JOIN shipment_charges c ON c.shipment_id = s.id AND c.deleted = FALSE "
                    + "WHERE s.deleted = FALSE AND s.status <> 'CANCELLED' AND c.billing_weight IS NULL "
                    + "AND c.rate_per_kg_override IS NULL "
                    + "ORDER BY s.company_id, s.created_at");
            int filled = 0, failed = 0;
            for (Map<String, Object> r : rows) {
                UUID company = uuid((byte[]) r.get("company_id"));
                UUID id = uuid((byte[]) r.get("id"));
                try {
                    if (asSystem(company, () -> shipments.fillBillingWeight(id)) != null) {
                        filled++;
                    }
                } catch (RuntimeException e) {
                    if (failed++ < 20) {
                        log.warn("Billing weight not filled for shipment {}: {}", id, e.toString());
                    }
                }
            }
            String result = "%d bookings looked at, %d billing weights filled, %d could not be priced".formatted(rows.size(), filled, failed);
            jdbc.update("INSERT INTO data_fix_runs (name, ran_at, result) VALUES (?, ?, ?)", NAME, Timestamp.from(Instant.now()), result);
            log.info("Billing weight backfill: {}", result);
        } catch (RuntimeException e) {
            log.error("Billing weight backfill stopped; it runs again at the next start", e);
        }
    }

    private static <T> T asSystem(UUID companyId, java.util.function.Supplier<T> action) {
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext scoped = SecurityContextHolder.createEmptyContext();
        AuthenticatedUser actor = new AuthenticatedUser(SYSTEM_USER_ID, companyId, "billing-weight@system",
                Set.of(Roles.COMPANY_ADMIN), Set.of("SHIPMENT_READ"), "system");
        scoped.setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, actor.authorities()));
        SecurityContextHolder.setContext(scoped);
        try {
            return CompanyContext.runAs(companyId, action);
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private static UUID uuid(byte[] b) {
        ByteBuffer bb = ByteBuffer.wrap(b);
        return new UUID(bb.getLong(), bb.getLong());
    }
}
