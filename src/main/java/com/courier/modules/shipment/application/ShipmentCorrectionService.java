package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Bulk Shipment Correction (company admin): look up pasted shipment numbers, then re-date their steps (booked, outscan,
 * inscan, out for delivery, delivered) and change their status.
 *
 * <p>The timeline stays append-only: a re-dated step is a new entry ({@code dateCorrection}) at the chosen time, and the
 * entries it replaces are marked superseded (kept, hidden from every read). A new delivered date is also written to the
 * delivery record, so delivery reports show it; the old value goes to the audit log. A status change goes through
 * {@link ShipmentService#overrideStatus}, with its rules (company setting on, reason, final statuses not changed).
 */
@Service
public class ShipmentCorrectionService {

    /** The steps whose date can be corrected, in timeline order (booked is the shipment's booking date). */
    public static final List<ShipmentStatus> STEPS = List.of(ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN,
            ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.DELIVERED);
    public static final int MAX_ROWS = 200;
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final ShipmentRepository shipments;
    private final ShipmentStatusHistoryRepository history;
    private final DeliveryAssignmentRepository assignments;
    private final ShipmentService shipmentService;
    private final AuditService auditService;
    private final PlatformTransactionManager txManager;
    private final Clock clock;

    @Autowired
    public ShipmentCorrectionService(ShipmentRepository shipments, ShipmentStatusHistoryRepository history,
                                     DeliveryAssignmentRepository assignments, ShipmentService shipmentService,
                                     AuditService auditService, PlatformTransactionManager txManager) {
        this(shipments, history, assignments, shipmentService, auditService, txManager, Clock.systemUTC());
    }

    ShipmentCorrectionService(ShipmentRepository shipments, ShipmentStatusHistoryRepository history,
                              DeliveryAssignmentRepository assignments, ShipmentService shipmentService,
                              AuditService auditService, PlatformTransactionManager txManager, Clock clock) {
        this.shipments = shipments;
        this.history = history;
        this.assignments = assignments;
        this.shipmentService = shipmentService;
        this.auditService = auditService;
        this.txManager = txManager;
        this.clock = clock;
    }

    /** One shipment as the table shows it. {@code dates}: the step's current date, null when it never happened. */
    public record Row(UUID id, String shipmentNumber, String trackingNumber, ShipmentStatus status, LocalDate bookingDate,
                      Map<ShipmentStatus, Instant> dates, String receiverName, String toCity) {
    }

    public record Lookup(List<Row> rows, List<String> notFound) {
    }

    /** One row to save. A null field is left as it is. */
    public record Change(UUID shipmentId, ShipmentStatus status, LocalDate bookingDate, Map<ShipmentStatus, Instant> dates) {
    }

    public record Outcome(UUID shipmentId, String shipmentNumber, boolean ok, String message, Row row) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public Lookup lookup(List<String> numbers) {
        UUID companyId = company();
        Set<String> wanted = new LinkedHashSet<>();
        for (String n : numbers == null ? List.<String>of() : numbers) {
            if (n != null && !n.isBlank()) wanted.add(n.trim());
        }
        if (wanted.isEmpty()) throw new BusinessRuleException("Paste at least one shipment number.");
        if (wanted.size() > MAX_ROWS) throw new BusinessRuleException("At most " + MAX_ROWS + " shipments at a time.");
        Map<String, Shipment> byNumber = new LinkedHashMap<>();
        for (Shipment s : shipments.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(companyId, wanted)) {
            if (s.getShipmentNumber() != null) byNumber.putIfAbsent(s.getShipmentNumber(), s);
            if (s.getTrackingNumber() != null) byNumber.putIfAbsent(s.getTrackingNumber(), s);
        }
        List<Row> rows = new ArrayList<>();
        List<String> notFound = new ArrayList<>();
        Set<UUID> seen = new LinkedHashSet<>();
        for (String n : wanted) {
            Shipment s = byNumber.get(n);
            if (s == null) notFound.add(n);
            else if (seen.add(s.getId())) rows.add(row(s, companyId));
        }
        return new Lookup(rows, notFound);
    }

    /** Saves each row on its own: one refused row does not stop the others. */
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public List<Outcome> save(List<Change> changes, String reason) {
        UUID companyId = company();
        if (changes == null || changes.isEmpty()) throw new BusinessRuleException("Nothing to save.");
        if (changes.size() > MAX_ROWS) throw new BusinessRuleException("At most " + MAX_ROWS + " shipments at a time.");
        if (reason == null || reason.isBlank()) throw new BusinessRuleException("A reason is required.");
        String why = reason.trim();
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        List<Outcome> out = new ArrayList<>();
        for (Change c : changes) {
            try {
                out.add(tx.execute(st -> apply(companyId, c, why)));
            } catch (RuntimeException e) {
                String number = c == null || c.shipmentId() == null ? null
                        : shipments.findById(c.shipmentId()).map(Shipment::getShipmentNumber).orElse(null);
                out.add(new Outcome(c == null ? null : c.shipmentId(), number, false, message(e), null));
            }
        }
        return out;
    }

    private Outcome apply(UUID companyId, Change c, String reason) {
        if (c == null || c.shipmentId() == null) throw new BusinessRuleException("A row has no shipment.");
        Shipment s = load(c.shipmentId(), companyId);
        Map<ShipmentStatus, Instant> dates = c.dates() == null ? Map.of() : c.dates();
        Instant now = clock.instant();
        for (Map.Entry<ShipmentStatus, Instant> e : dates.entrySet()) {
            if (!STEPS.contains(e.getKey())) throw new BusinessRuleException(e.getKey() + " is not a step whose date can be set.");
            if (e.getValue() != null && e.getValue().isAfter(now)) {
                throw new BusinessRuleException(label(e.getKey()) + " date cannot be in the future.");
            }
        }
        if (c.bookingDate() != null && c.bookingDate().isAfter(LocalDate.now(clock.withZone(INDIA)))) {
            throw new BusinessRuleException("Booked date cannot be in the future.");
        }
        List<String> done = new ArrayList<>();
        String warning = null;

        if (c.status() != null && c.status() != s.getStatus()) {
            ShipmentStatus from = s.getStatus();
            var result = shipmentService.overrideStatus(s.getId(), new ShipmentService.OverrideStatusCommand(
                    c.status(), reason, null, null, null, null, null, null, null, null));
            warning = result.warning();
            s = load(s.getId(), companyId);
            done.add("status " + from + " → " + s.getStatus());
        }

        if (c.bookingDate() != null && !c.bookingDate().equals(s.getBookingDate())) {
            LocalDate old = s.getBookingDate();
            s.setBookingDate(c.bookingDate());
            shipments.save(s);
            done.add("booked " + old + " → " + c.bookingDate());
        }

        Map<ShipmentStatus, List<ShipmentStatusHistory>> steps = stepsOf(s.getId(), companyId);
        for (ShipmentStatus step : STEPS) {
            Instant at = dates.get(step);
            if (at == null) continue;
            List<ShipmentStatusHistory> existing = steps.getOrDefault(step, List.of());
            ShipmentStatusHistory latest = existing.isEmpty() ? null : existing.get(existing.size() - 1);
            Instant current = step == ShipmentStatus.DELIVERED ? deliveredAt(s.getId(), companyId, latest) : latest == null ? null : latest.getChangedAt();
            if (at.equals(current)) continue;
            if (latest == null && !reached(s.getStatus(), step)) {
                throw new BusinessRuleException("This shipment has no " + label(step) + " step yet; change its status first.");
            }
            // A step the shipment passed without an entry (a forced status jump, or an import) gets one at the given date.
            ShipmentStatusHistory entry = ShipmentStatusHistory.builder()
                    .shipmentId(s.getId())
                    .branchId(latest != null ? latest.getBranchId() : null)
                    .manifestId(latest != null ? latest.getManifestId() : s.getManifestId())
                    .vehicleId(latest != null ? latest.getVehicleId() : null)
                    .status(step)
                    .previousStatus(latest != null ? latest.getPreviousStatus() : stepBefore(step))
                    .remarks(trim500(label(step) + " date corrected by hand: " + reason))
                    .changedBy(SecurityUtils.getCurrentUserId().orElse(null))
                    .changedAt(at)
                    .dateCorrection(true)
                    .build();
            entry.setCompanyId(companyId);
            history.save(entry);
            history.supersedeStep(companyId, s.getId(), step, entry.getId());
            if (step == ShipmentStatus.DELIVERED) {
                assignments.findByShipmentIdWithinCompany(s.getId(), companyId)
                        .filter(a -> a.getDeliveredAt() != null)
                        .ifPresent(a -> { a.setDeliveredAt(at); assignments.save(a); });
            }
            done.add(label(step).toLowerCase() + " " + (current == null ? "none" : current) + " → " + at);
        }

        if (done.isEmpty()) {
            return new Outcome(s.getId(), s.getShipmentNumber(), true, "No change.", row(s, companyId));
        }
        // A new booked or outscan date moves the expected delivery date (outscan date + delivery time once outscanned).
        shipments.flush();
        shipmentService.refreshExpectedDelivery(s.getId());
        s = load(s.getId(), companyId);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("shipmentNumber", s.getShipmentNumber());
        details.put("changes", String.join("; ", done));
        details.put("reason", reason);
        auditService.record(AuditAction.SHIPMENT_UPDATED, "Shipment", s.getId(), details);
        String msg = "Saved." + (warning == null ? "" : " " + warning);
        return new Outcome(s.getId(), s.getShipmentNumber(), true, msg, row(s, companyId));
    }

    /** True when a shipment at {@code status} has gone through {@code step} (outscan, inscan, out for delivery, delivered). */
    static boolean reached(ShipmentStatus status, ShipmentStatus step) {
        int at = STEPS.indexOf(status);
        return at >= 0 && at >= STEPS.indexOf(step);
    }

    private static ShipmentStatus stepBefore(ShipmentStatus step) {
        int i = STEPS.indexOf(step);
        return i <= 0 ? ShipmentStatus.BOOKED : STEPS.get(i - 1);
    }

    private Row row(Shipment s, UUID companyId) {
        Map<ShipmentStatus, List<ShipmentStatusHistory>> steps = stepsOf(s.getId(), companyId);
        Map<ShipmentStatus, Instant> dates = new EnumMap<>(ShipmentStatus.class);
        for (ShipmentStatus step : STEPS) {
            List<ShipmentStatusHistory> rows = steps.getOrDefault(step, List.of());
            ShipmentStatusHistory latest = rows.isEmpty() ? null : rows.get(rows.size() - 1);
            Instant at = step == ShipmentStatus.DELIVERED ? deliveredAt(s.getId(), companyId, latest)
                    : latest == null ? null : latest.getChangedAt();
            dates.put(step, at);
        }
        return new Row(s.getId(), s.getShipmentNumber(), s.getTrackingNumber(), s.getStatus(), s.getBookingDate(), dates,
                s.getReceiverName(), s.getToCity());
    }

    /** The visible timeline, by step, oldest first. */
    private Map<ShipmentStatus, List<ShipmentStatusHistory>> stepsOf(UUID shipmentId, UUID companyId) {
        Map<ShipmentStatus, List<ShipmentStatusHistory>> out = new EnumMap<>(ShipmentStatus.class);
        history.findAllByShipmentIdWithinCompany(shipmentId, companyId).stream()
                .filter(h -> h.getStatus() != null && h.getChangedAt() != null)
                .sorted(Comparator.comparing(ShipmentStatusHistory::getChangedAt))
                .forEach(h -> out.computeIfAbsent(h.getStatus(), k -> new ArrayList<>()).add(h));
        return out;
    }

    /** Delivered: the delivery record's time when there is one (what the delivery reports show), else the timeline's. */
    private Instant deliveredAt(UUID shipmentId, UUID companyId, ShipmentStatusHistory latest) {
        if (latest != null && latest.isDateCorrection()) return latest.getChangedAt();
        Optional<Instant> fromAssignment = assignments.findByShipmentIdWithinCompany(shipmentId, companyId)
                .map(DeliveryAssignment::getDeliveredAt);
        return fromAssignment.orElse(latest == null ? null : latest.getChangedAt());
    }

    private Shipment load(UUID id, UUID companyId) {
        return shipments.findById(id).filter(s -> Objects.equals(s.getCompanyId(), companyId))
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", id));
    }

    private static UUID company() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException("No company is bound to this request."));
    }

    static String label(ShipmentStatus step) {
        return switch (step) {
            case DISPATCHED -> "Outscan";
            case IN_SCAN -> "Inscan";
            case OUT_FOR_DELIVERY -> "Out for delivery";
            case DELIVERED -> "Delivered";
            default -> step.name();
        };
    }

    private static String trim500(String s) {
        return s.length() > 500 ? s.substring(0, 500) : s;
    }

    private static String message(RuntimeException e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? "Could not save this shipment." : m;
    }
}
