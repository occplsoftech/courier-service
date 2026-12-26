package com.courier.modules.coloaderlane.application;

import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Plain SQL over the manifests that ran on a lane. No authorization. */
@Component
@RequiredArgsConstructor
class LaneTripQueries {

    private static final DateTimeFormatter SQL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);

    private final EntityManager em;

    /**
     * One manifest that left the lane's first hub for its second with one of its co-loaders. {@code arrivedAt}: its first
     * parcel was scanned in. {@code marked}: parcels reported short or missing at the second hub. {@code shortAll}: those
     * and the ones never scanned in.
     */
    record TripRow(UUID laneId, UUID manifestId, String manifestNumber, UUID coLoaderId, Instant departedAt, Instant arrivedAt,
                   int parcels, int marked, int shortAll, int damaged, int claims, BigDecimal claimAmount) {
    }

    /** Newest first. A lane that is not live is read from its trial's first day when that is earlier than {@code since}. */
    List<TripRow> trips(UUID companyId, UUID laneId, LocalDate since) {
        // A parcel that comes in at a hub on its way has already left the manifest, so that history row names none: its arrival
        // is the first row after it left.
        // Times are stored as UTC clock readings, so they are read as such whatever the database session's zone is.
        return rows(em.createNativeQuery("""
                SELECT t.lane_id, t.id, t.manifest_number, t.co_loader_id,
                       TIMESTAMPDIFF(SECOND, '1970-01-01 00:00:00', t.departed),
                       TIMESTAMPDIFF(SECOND, '1970-01-01 00:00:00', COALESCE(LEAST(MIN(t.seen), t.hub_received_at), MIN(t.seen), t.hub_received_at)),
                       COUNT(t.shipment_id), COALESCE(SUM(t.marked), 0), COALESCE(SUM(t.marked OR t.seen IS NULL), 0),
                       COALESCE(SUM(t.damaged), 0), t.claims, t.claim_amount
                FROM (SELECT l.id lane_id, m.id, m.manifest_number, m.co_loader_id, m.hub_received_at, h.shipment_id,
                             COALESCE(m.departure_time, m.dispatched_at) departed,
                             (SELECT MIN(a.changed_at) FROM shipment_status_history a
                              WHERE a.company_id = m.company_id AND a.shipment_id = h.shipment_id AND a.changed_at >= h.left_at
                                AND a.previous_status = 'DISPATCHED' AND a.status NOT IN ('DISPATCHED', 'BOOKED', 'CANCELLED')
                                AND a.deleted = 0 AND a.superseded = 0) seen,
                             (EXISTS (SELECT 1 FROM shipment_exceptions e WHERE e.company_id = m.company_id AND e.shipment_id = h.shipment_id
                                       AND e.hub_branch_id = l.to_hub_id AND e.exception_type IN ('SHORT', 'MISSING')
                                       AND e.raised_at >= m.dispatched_at AND e.deleted = 0)
                              OR EXISTS (SELECT 1 FROM manifest_box_exceptions b WHERE b.manifest_id = m.id AND b.shipment_id = h.shipment_id
                                          AND b.kind = 'SHORT' AND b.deleted = 0)) marked,
                             EXISTS (SELECT 1 FROM shipment_exceptions e WHERE e.company_id = m.company_id AND e.shipment_id = h.shipment_id
                                      AND e.hub_branch_id = l.to_hub_id AND e.exception_type = 'DAMAGED'
                                      AND e.raised_at >= m.dispatched_at AND e.deleted = 0) damaged,
                             (SELECT COUNT(*) FROM adjustment_notes n JOIN cost_lines c ON c.id = n.cost_line_id
                              WHERE c.company_id = m.company_id AND c.source_type = 'MANIFEST_DISPATCH' AND c.source_id = m.id
                                AND n.note_type = 'DEBIT' AND n.status <> 'REJECTED' AND n.deleted = 0) claims,
                             (SELECT COALESCE(SUM(n.amount), 0) FROM adjustment_notes n JOIN cost_lines c ON c.id = n.cost_line_id
                              WHERE c.company_id = m.company_id AND c.source_type = 'MANIFEST_DISPATCH' AND c.source_id = m.id
                                AND n.note_type = 'DEBIT' AND n.status <> 'REJECTED' AND n.deleted = 0) claim_amount
                      FROM co_loader_lanes l
                      JOIN manifests m ON m.company_id = l.company_id AND m.booking_branch_id = l.from_hub_id
                           AND m.delivery_branch_id = l.to_hub_id AND m.status <> 'CREATED' AND m.deleted = 0
                      LEFT JOIN LATERAL (SELECT d.shipment_id, MIN(d.changed_at) left_at FROM shipment_status_history d
                                         WHERE d.company_id = m.company_id AND d.manifest_id = m.id AND d.status = 'DISPATCHED'
                                           AND d.deleted = 0 AND d.superseded = 0
                                         GROUP BY d.shipment_id) h ON TRUE
                      WHERE l.company_id = :company AND l.deleted = 0 AND (:lane = '' OR l.id = UNHEX(:lane))
                        AND EXISTS (SELECT 1 FROM co_loader_lane_options o
                                    WHERE o.lane_id = l.id AND o.co_loader_id = m.co_loader_id AND o.deleted = 0)
                        AND m.dispatched_at >= IF(l.status = 'LIVE', CAST(:since AS DATETIME),
                             LEAST(CAST(:since AS DATETIME), CAST(l.trial_from AS DATETIME) - INTERVAL 1 DAY))) t
                GROUP BY t.lane_id, t.id, t.manifest_number, t.co_loader_id, t.departed, t.hub_received_at, t.claims, t.claim_amount
                ORDER BY t.departed DESC""")
                .setParameter("company", TimeOrderedUuid.toBytes(companyId))
                .setParameter("lane", laneId == null ? "" : laneId.toString().replace("-", ""))
                .setParameter("since", SQL.format(since.atStartOfDay(CoLoaderLaneService.INDIA).toInstant()))).stream()
                .map(r -> new TripRow(id(r[0]), id(r[1]), (String) r[2], id(r[3]), at(r[4]), at(r[5]), num(r[6]), num(r[7]), num(r[8]),
                        num(r[9]), num(r[10]), r[11] == null ? BigDecimal.ZERO : new BigDecimal(r[11].toString())))
                .toList();
    }

    /** The co-loaders with an approved rate card on that day; a trip with any other one is not priced. */
    Set<UUID> withRateCard(UUID companyId, LocalDate on) {
        Set<UUID> out = new HashSet<>();
        for (Object v : em.createNativeQuery("""
                SELECT DISTINCT p.co_loader_id FROM rate_cards c JOIN billing_partners p ON p.id = c.partner_id AND p.deleted = 0
                WHERE c.company_id = :company AND c.partner_role = 'CO_LOADER' AND c.status = 'APPROVED' AND c.deleted = 0
                  AND p.co_loader_id IS NOT NULL AND c.valid_from <= :day AND (c.valid_to IS NULL OR c.valid_to >= :day)""")
                .setParameter("company", TimeOrderedUuid.toBytes(companyId)).setParameter("day", on).getResultList()) {
            out.add(id(v));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Object[]> rows(jakarta.persistence.Query q) {
        return (List<Object[]>) q.getResultList();
    }

    private static UUID id(Object v) {
        return TimeOrderedUuid.fromBytes((byte[]) v);
    }

    private static Instant at(Object v) {
        return v == null ? null : Instant.ofEpochSecond(((Number) v).longValue());
    }

    private static int num(Object v) {
        return ((Number) v).intValue();
    }
}
