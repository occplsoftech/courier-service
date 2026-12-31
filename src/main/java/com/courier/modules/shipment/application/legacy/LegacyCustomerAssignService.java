package com.courier.modules.shipment.application.legacy;

import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.shipment.application.CreditAmountPolicy;
import com.courier.modules.shipment.application.ShipmentChangeLog;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Assign Customers (company admin): Import Old Shipments links a shipment to a business customer only when the names are
 * the same, so the others show no customer in the MIS. This lists those shipments by consigner name and links every
 * shipment of a name to the customer chosen for it.
 *
 * <p>Only shipments of the old software without a customer are touched, and only their customer: the sender, weight and
 * price stay, and they stay out of customer invoices (they were billed in the old software). Bookings made here are left
 * out, as linking one would make it billable. Each shipment's change is kept in its change history.
 */
@Service
@RequiredArgsConstructor
public class LegacyCustomerAssignService {

    /** Shipments one save may change: each gets its own history entry. */
    static final int MAX_SHIPMENTS = 5_000;
    static final String SOURCE = "ASSIGN_CUSTOMER";
    private static final int CHUNK = 1_000;

    private final NamedParameterJdbcTemplate jdbc;
    private final CreditAmountPolicy creditModes;
    private final ShipmentChangeLog changeLog;
    private final AuditService auditService;

    /** Which shipments: booked from/to (inclusive, null = no limit); {@code creditOnly}: To Be Billed ones only. */
    public record Scope(LocalDate from, LocalDate to, boolean creditOnly) {
    }

    /** One consigner name, with how many of its shipments have no customer and when they were booked. */
    public record Name(String consigner, long shipments, LocalDate firstBooked, LocalDate lastBooked) {
    }

    public record Assignment(String consigner, UUID customerId) {
    }

    public record Assigned(String consigner, UUID customerId, int shipments) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public List<Name> names(Scope scope) {
        Query q = query(company(), scope);
        return jdbc.query("SELECT MIN(s.sender_name) AS consigner, COUNT(*) AS n, MIN(s.booking_date) AS first_day, "
                        + "MAX(s.booking_date) AS last_day FROM shipments s WHERE " + q.where
                        + " GROUP BY s.sender_name ORDER BY n DESC, consigner", q.params,
                (rs, i) -> new Name(rs.getString("consigner"), rs.getLong("n"),
                        rs.getObject("first_day", LocalDate.class), rs.getObject("last_day", LocalDate.class)));
    }

    /** Links every shipment of each name, within {@code scope}, to its customer. All of them are saved, or none. */
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public List<Assigned> assign(Scope scope, List<Assignment> assignments) {
        UUID companyId = company();
        if (assignments == null || assignments.isEmpty()) {
            throw new BusinessRuleException("Choose a customer for at least one name.");
        }
        Set<String> seen = new HashSet<>();
        for (Assignment a : assignments) {
            if (a.consigner() == null || a.consigner().isBlank() || a.customerId() == null) {
                throw new BusinessRuleException("Each line needs a consigner name and a customer.");
            }
            if (!seen.add(a.consigner().toLowerCase(Locale.ROOT))) {
                throw new BusinessRuleException("'%s' is listed twice.".formatted(a.consigner()));
            }
        }
        requireBusinessCustomers(companyId, assignments.stream().map(Assignment::customerId).distinct().toList());

        Query q = query(companyId, scope);
        Map<Assignment, List<UUID>> found = new LinkedHashMap<>();
        int total = 0;
        for (Assignment a : assignments) {
            // Locked, so that a shipment given a customer meanwhile is never changed.
            List<UUID> ids = jdbc.query("SELECT s.id FROM shipments s WHERE " + q.where
                            + " AND s.sender_name = :name ORDER BY s.id LIMIT " + (MAX_SHIPMENTS + 1) + " FOR UPDATE",
                    new MapSqlParameterSource(q.params.getValues()).addValue("name", a.consigner()),
                    (rs, i) -> TimeOrderedUuid.fromBytes(rs.getBytes(1)));
            total += ids.size();
            if (total > MAX_SHIPMENTS) {
                throw new BusinessRuleException("More than %,d shipments: choose a shorter period or fewer names.".formatted(MAX_SHIPMENTS));
            }
            found.put(a, ids);
        }

        List<Assigned> out = new ArrayList<>();
        Timestamp now = Timestamp.from(Instant.now());
        byte[] by = SecurityUtils.getCurrentUserId().map(TimeOrderedUuid::toBytes).orElse(null);
        for (Map.Entry<Assignment, List<UUID>> e : found.entrySet()) {
            UUID customerId = e.getKey().customerId();
            List<UUID> ids = e.getValue();
            for (int i = 0; i < ids.size(); i += CHUNK) {
                // A new version, so that an edit opened before this is told its copy is old.
                jdbc.update("UPDATE shipments SET business_customer_id = :customer, updated_at = :now, updated_by = :by, "
                        + "version = version + 1 WHERE company_id = :c AND id IN (:ids)", new MapSqlParameterSource()
                        .addValue("customer", TimeOrderedUuid.toBytes(customerId)).addValue("now", now).addValue("by", by)
                        .addValue("c", TimeOrderedUuid.toBytes(companyId))
                        .addValue("ids", ids.subList(i, Math.min(ids.size(), i + CHUNK)).stream().map(TimeOrderedUuid::toBytes).toList()));
            }
            Map<String, String> before = new HashMap<>();
            before.put("Credit client", null);
            for (UUID id : ids) {
                changeLog.record(companyId, id, before, Map.of("Credit client", customerId.toString()), SOURCE);
            }
            if (!ids.isEmpty()) {
                auditService.record(AuditAction.SHIPMENT_UPDATED, "Customer", customerId, Map.of(
                        "source", SOURCE, "consigner", e.getKey().consigner(), "shipments", ids.size()));
            }
            out.add(new Assigned(e.getKey().consigner(), customerId, ids.size()));
        }
        return out;
    }

    private void requireBusinessCustomers(UUID companyId, List<UUID> ids) {
        Integer found = jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE company_id = :c AND deleted = FALSE "
                + "AND customer_type = :type AND id IN (:ids)", new MapSqlParameterSource()
                .addValue("c", TimeOrderedUuid.toBytes(companyId)).addValue("type", CustomerType.BUSINESS.name())
                .addValue("ids", ids.stream().map(TimeOrderedUuid::toBytes).toList()), Integer.class);
        if (found == null || found != ids.size()) {
            throw new BusinessRuleException("A chosen customer is not a business customer of this company. Reload the page and choose again.");
        }
    }

    private record Query(String where, MapSqlParameterSource params) {
    }

    private Query query(UUID companyId, Scope scope) {
        MapSqlParameterSource p = new MapSqlParameterSource("c", TimeOrderedUuid.toBytes(companyId));
        StringBuilder w = new StringBuilder("s.company_id = :c AND s.deleted = FALSE AND s.legacy_order_id IS NOT NULL "
                + "AND s.business_customer_id IS NULL AND s.status <> 'CANCELLED' AND TRIM(COALESCE(s.sender_name, '')) <> ''");
        if (scope.from() != null && scope.to() != null && scope.to().isBefore(scope.from())) {
            throw new BusinessRuleException("The 'to' date is before the 'from' date.");
        }
        if (scope.from() != null) {
            w.append(" AND s.booking_date >= :from");
            p.addValue("from", scope.from());
        }
        if (scope.to() != null) {
            w.append(" AND s.booking_date <= :to");
            p.addValue("to", scope.to());
        }
        if (scope.creditOnly()) {
            Set<UUID> modes = creditModes.creditModeIds(companyId);
            if (modes.isEmpty()) {
                w.append(" AND FALSE");
            } else {
                w.append(" AND s.payment_mode_id IN (:modes)");
                p.addValue("modes", modes.stream().map(TimeOrderedUuid::toBytes).toList());
            }
        }
        return new Query(w.toString(), p);
    }

    private static UUID company() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException("No company selected."));
    }
}
