package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.ShipmentFieldChange;
import com.courier.modules.shipment.domain.ShipmentFieldChangeRepository;
import com.courier.shared.security.SecurityUtils;
import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Stores every field a shipment edit changed, old → new, with who and when (V220), and reads them back for the
 * shipment page's change history. The service, package and payment types are stored by name, not id.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShipmentChangeLog {

    /** One stored change, with the name of whoever made it. */
    public record Change(Instant changedAt, UUID changedBy, String changedByName, String source, UUID changeSet,
                         String field, String oldValue, String newValue) {
    }

    /** Snapshot keys holding an id, and where its name is read from. */
    private static final Map<String, String> NAMED = Map.of(
            "Service type", "name FROM master_service_types", "Package type", "name FROM master_package_types",
            "Payment mode", "name FROM master_payment_modes", "Booking branch", "branch_name FROM branches",
            "Delivery branch", "branch_name FROM branches", "Receiver area", "name FROM master_areas",
            "Crossing branches", "branch_name FROM branches",
            "Credit client", "COALESCE(NULLIF(TRIM(company_name), ''), CONCAT_WS(' ', first_name, last_name)) FROM customers");

    private final ShipmentFieldChangeRepository repository;

    @PersistenceContext
    private EntityManager em;

    /** Writes one row per field whose value differs between {@code before} and {@code after}; returns how many. */
    public int record(UUID companyId, UUID shipmentId, Map<String, String> before, Map<String, String> after, String source) {
        UUID changeSet = TimeOrderedUuid.generate();
        UUID by = SecurityUtils.getCurrentUserId().orElse(null);
        Instant at = Instant.now();
        List<ShipmentFieldChange> rows = new ArrayList<>();
        for (Map.Entry<String, String> e : after.entrySet()) {
            String was = clean(before.get(e.getKey())), now = clean(e.getValue());
            if (Objects.equals(was, now)) continue;
            String table = NAMED.get(e.getKey());
            ShipmentFieldChange row = ShipmentFieldChange.builder()
                    .shipmentId(shipmentId).changeSet(changeSet).source(source).fieldName(e.getKey())
                    .oldValue(cut(table == null ? was : nameOf(table, was)))
                    .newValue(cut(table == null ? now : nameOf(table, now)))
                    .changedBy(by).changedAt(at).build();
            row.setCompanyId(companyId);
            rows.add(row);
        }
        repository.saveAll(rows);
        return rows.size();
    }

    /** The shipment's stored changes, newest first. */
    @SuppressWarnings("unchecked")
    public List<Change> list(UUID companyId, UUID shipmentId) {
        List<Object[]> rows = em.createNativeQuery("""
                SELECT c.changed_at, c.changed_by,
                       COALESCE(NULLIF(u.display_name, ''), NULLIF(TRIM(CONCAT_WS(' ', u.first_name, u.last_name)), ''), u.email),
                       c.source, c.change_set, c.field_name, c.old_value, c.new_value
                FROM shipment_field_changes c LEFT JOIN users u ON u.id = c.changed_by
                WHERE c.company_id = :c AND c.shipment_id = :s AND c.deleted = 0
                ORDER BY c.changed_at DESC, c.id ASC""")
                .setParameter("c", TimeOrderedUuid.toBytes(companyId))
                .setParameter("s", TimeOrderedUuid.toBytes(shipmentId))
                .getResultList();
        List<Change> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(new Change(instant(r[0]), uuid(r[1]), (String) r[2], (String) r[3], uuid(r[4]),
                    (String) r[5], (String) r[6], (String) r[7]));
        }
        return out;
    }

    /** The name for an id (or several, comma separated) held as text; the id itself when it is not found. */
    private String nameOf(String table, String id) {
        if (id == null) return null;
        if (id.contains(", ")) {
            return Arrays.stream(id.split(", ")).map(one -> nameOf(table, one)).collect(Collectors.joining(", "));
        }
        try {
            List<?> found = em.createNativeQuery("SELECT " + table + " WHERE id = :id")
                    .setParameter("id", TimeOrderedUuid.toBytes(UUID.fromString(id))).getResultList();
            return found.isEmpty() || found.get(0) == null ? id : found.get(0).toString();
        } catch (RuntimeException e) {
            log.debug("Shipment change log: no name for {} {}: {}", table, id, e.getMessage());
            return id;
        }
    }

    private static String clean(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static String cut(String v) {
        return v == null || v.length() <= 1000 ? v : v.substring(0, 999) + "…";
    }

    private static Instant instant(Object v) {
        return v instanceof Timestamp t ? t.toInstant() : v instanceof Instant i ? i
                : v instanceof java.time.OffsetDateTime o ? o.toInstant()
                : v instanceof java.time.LocalDateTime l ? l.toInstant(java.time.ZoneOffset.UTC) : null;
    }

    private static UUID uuid(Object v) {
        return v instanceof byte[] b && b.length == 16 ? TimeOrderedUuid.fromBytes(b) : null;
    }
}
