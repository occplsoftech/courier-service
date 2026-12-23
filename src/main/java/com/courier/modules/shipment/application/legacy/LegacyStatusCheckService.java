package com.courier.modules.shipment.application.legacy;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchStatus;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.shipment.application.legacy.LegacySheet.OldRow;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Old Software Status Check (owner, 2026-12-08): compares the old software's export with our shipments and moves ours on
 * where the old software is ahead. It never adds a shipment; that is {@link LegacyShipmentImportService}.
 * <ul>
 *   <li>The Order ID is matched to our shipment number, tracking number or old Order ID; only Order ID and Status are needed.</li>
 *   <li>A status only moves forward. A shipment that is in another flow here (load sheet, in transit, courier, return) or
 *       already final is listed for review and left alone.</li>
 *   <li>No money moves and no customer message is sent. A shipment booked here whose change should move money (COD / To Pay,
 *       a cancellation) is therefore left for review, to be done on its normal screen.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LegacyStatusCheckService {

    private static final String COMPANY_ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final List<String> REQUIRED = List.of("Order ID", "Status");

    /** CHANGED: moves on (or, once applied, moved on). REVIEW: found and different, not changed. */
    public enum Outcome { CHANGED, SAME, REVIEW, NOT_FOUND, ERROR }

    /** {@code ourStatus} is the status here before any change. */
    public record CheckedRow(int row, String orderId, UUID shipmentId, String shipmentNumber, String customer, String consignee,
                             String oldStatus, ShipmentStatus sheetStatus, ShipmentStatus ourStatus, Outcome outcome,
                             String message) {
    }

    /** {@code found} counts every row whose number is in our system, whatever its outcome. */
    public record StatusReport(boolean applied, int rows, int found, int changed, int same, int review, int notFound, int errors,
                               List<CheckedRow> lines) {
    }

    private record Plan(OldRow r, Shipment shipment, UUID branchId, CheckedRow line) {
    }

    private final EntityManager em;
    private final BranchRepository branchRepository;
    private final PaymentModeRepository paymentModes;
    private final ShipmentRepository shipmentRepository;
    private final ShipmentStatusHistoryRepository historyRepository;
    private final DeliveryAssignmentRepository assignmentRepository;

    /** Compares the sheet with our shipments; saves nothing. */
    @Transactional(readOnly = true)
    @PreAuthorize(COMPANY_ADMIN)
    public StatusReport preview(InputStream file) throws IOException {
        return report(plan(LegacySheet.read(file, REQUIRED), company()), false);
    }

    /** Compares again and moves on the shipments the old software is ahead of. */
    @Transactional
    @PreAuthorize(COMPANY_ADMIN)
    public StatusReport apply(InputStream file) throws IOException {
        UUID companyId = company();
        List<Plan> plans = plan(LegacySheet.read(file, REQUIRED), companyId);
        advance(plans.stream().filter(p -> p.line().outcome() == Outcome.CHANGED).toList(), companyId);
        StatusReport r = report(plans, true);
        log.info("Old-software status check in company {}: {} changed, {} same, {} to review, {} not found, {} with errors",
                companyId, r.changed(), r.same(), r.review(), r.notFound(), r.errors());
        return r;
    }

    /**
     * A sample sheet: the two columns read (Order ID, Status) with sample rows on the first sheet, and the status words
     * understood on a second one. Only the first sheet is read, so the second can stay in the file.
     */
    @PreAuthorize(COMPANY_ADMIN)
    public byte[] template() {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle head = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            head.setFont(bold);
            Sheet sheet = wb.createSheet("Shipments");
            write(sheet, head, new String[]{"Order ID", "Status"},
                    new String[][]{{"OCCPL00131", "Delivered"}, {"OCCPL00132", "Out for delivery"}, {"OCCPL00133", "Pending for outscan"}});
            write(wb.createSheet("Status words"), head, new String[]{"Status in the sheet", "Means here"},
                    new String[][]{
                            {"Pending for inscan, Pending inscan, Booked", "Booked"},
                            {"Pending for outscan, Pending outscan, Inscan, In scan", "In-scanned"},
                            {"Delivery, Out for delivery, Outscan, Out scan", "Out for delivery (DRS)"},
                            {"Delivered", "Delivered"},
                            {"Cancel, Cancelled, Canceled", "Cancelled (one booked here is listed for review instead)"},
                            {"Anything else", "Listed for review, not changed"}});
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(Sheet sheet, CellStyle head, String[] header, String[][] rows) {
        Row h = sheet.createRow(0);
        for (int i = 0; i < header.length; i++) {
            Cell c = h.createCell(i);
            c.setCellValue(header[i]);
            c.setCellStyle(head);
            sheet.setColumnWidth(i, (i == 0 ? 44 : 36) * 256);
        }
        for (int r = 0; r < rows.length; r++) {
            Row row = sheet.createRow(r + 1);
            for (int i = 0; i < rows[r].length; i++) {
                row.createCell(i).setCellValue(rows[r][i]);
            }
        }
    }

    // ------------------------------------------------------------------ comparing

    private List<Plan> plan(List<OldRow> rows, UUID companyId) {
        if (rows.isEmpty()) {
            throw new BusinessRuleException("The sheet has no shipments.");
        }
        Map<String, Integer> times = new HashMap<>();
        for (OldRow r : rows) {
            if (r.orderId() != null) times.merge(key(r.orderId()), 1, Integer::sum);
        }
        Map<String, Set<Shipment>> ours = shipmentsByNumber(companyId, times.keySet());
        List<Branch> branches = branchRepository.findAllByCompanyIdAndStatusOrderByBranchCodeAsc(companyId, BranchStatus.ACTIVE);
        Set<UUID> modeIds = ours.values().stream().flatMap(Set::stream).map(Shipment::getPaymentModeId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Set<UUID> collectLater = paymentModes.findAllById(modeIds).stream().filter(PaymentMode::isCollectAtDelivery)
                .map(PaymentMode::getId).collect(Collectors.toSet());

        List<Plan> plans = new ArrayList<>();
        for (OldRow r : rows) {
            if (r.orderId() == null) {
                plans.add(row(r, null, null, null, Outcome.ERROR, "No Order ID."));
                continue;
            }
            Set<Shipment> matches = ours.getOrDefault(key(r.orderId()), Set.of());
            Shipment s = matches.isEmpty() ? null : matches.iterator().next();
            ShipmentStatus target = LegacyShipmentImportService.status(r.status());
            if (times.get(key(r.orderId())) > 1) {
                plans.add(row(r, s, target, null, Outcome.ERROR, "This number is in the sheet more than once."));
            } else if (s == null) {
                plans.add(row(r, null, target, null, Outcome.NOT_FOUND, null));
            } else if (target == null) {
                plans.add(row(r, s, null, null, Outcome.ERROR,
                        r.status() == null ? "No status." : "Unknown status \"" + r.status() + "\"."));
            } else if (matches.size() > 1) {
                plans.add(row(r, s, target, null, Outcome.REVIEW, "This number matches more than one shipment here."));
            } else if (s.getStatus() == target) {
                plans.add(row(r, s, target, null, Outcome.SAME, null));
            } else {
                UUID branchId = branch(s, r, branches);
                String blocker = blocker(s, target, collectLater, branchId);
                plans.add(row(r, s, target, branchId, blocker == null ? Outcome.CHANGED : Outcome.REVIEW, blocker));
            }
        }
        return plans;
    }

    /** Why this shipment is not moved to {@code target} automatically; null when it is. */
    private static String blocker(Shipment s, ShipmentStatus target, Set<UUID> collectLater, UUID branchId) {
        ShipmentStatus now = s.getStatus();
        if (now.isTerminal()) return "Already final here.";
        if (s.isRto()) return "Being returned to the sender here.";
        if (s.getForwardState() != null || now == ShipmentStatus.FORWARDED) return "Handed to a courier here.";
        if (LegacyShipmentImportService.rank(now) < 0) return "On a load sheet or in transit here.";
        if (LegacyShipmentImportService.rank(target) < LegacyShipmentImportService.rank(now)) return "Further ahead here than in the sheet.";
        if (s.getLegacyOrderId() == null) {
            if (target == ShipmentStatus.CANCELLED) return "Booked here: cancel it on its own page, so its payment is handled.";
            if (collectLater.contains(s.getPaymentModeId()) || s.getCodAmount() != null && s.getCodAmount().signum() > 0) {
                return "COD / To Pay booked here: update it on the normal screens, so the collection is recorded.";
            }
        }
        if (branchId == null && target != ShipmentStatus.CANCELLED) return "No delivery branch here, and the sheet's branch does not match ours.";
        return null;
    }

    /** Where the shipment is: its own delivery branch, else the sheet's; an imported one follows the sheet first. */
    private static UUID branch(Shipment s, OldRow r, List<Branch> branches) {
        Branch b = r.branch() == null ? null : LegacyShipmentImportService.matchBranch(r.branch(), branches);
        UUID sheet = b == null ? null : b.getId();
        UUID own = s.getDeliveryBranchId();
        return s.getLegacyOrderId() != null ? (sheet != null ? sheet : own) : (own != null ? own : sheet);
    }

    private static Plan row(OldRow r, Shipment s, ShipmentStatus target, UUID branchId, Outcome outcome, String message) {
        return new Plan(r, s, branchId, new CheckedRow(r.rowNumber(), r.orderId(), s == null ? null : s.getId(),
                s == null ? null : s.getShipmentNumber(), r.customerName(), r.consigneeName(), r.status(), target,
                s == null ? null : s.getStatus(), outcome, message));
    }

    private static StatusReport report(List<Plan> plans, boolean applied) {
        Map<Outcome, Integer> n = new HashMap<>();
        plans.forEach(p -> n.merge(p.line().outcome(), 1, Integer::sum));
        int found = (int) plans.stream().filter(p -> p.shipment() != null).count();
        return new StatusReport(applied, plans.size(), found, n.getOrDefault(Outcome.CHANGED, 0), n.getOrDefault(Outcome.SAME, 0),
                n.getOrDefault(Outcome.REVIEW, 0), n.getOrDefault(Outcome.NOT_FOUND, 0), n.getOrDefault(Outcome.ERROR, 0),
                plans.stream().map(Plan::line).toList());
    }

    // ------------------------------------------------------------------ writing

    private void advance(List<Plan> plans, UUID companyId) {
        // Everything is looked up before the first change: each query after one would re-check every loaded shipment.
        Map<UUID, DeliveryAssignment> assignments = new HashMap<>();
        for (List<UUID> ids : LegacyShipmentImportService.chunks(plans.stream().map(p -> p.shipment().getId()).toList())) {
            assignmentRepository.restoreAllRemoved(TimeOrderedUuid.toBytes(companyId), ids.stream().map(TimeOrderedUuid::toBytes).toList());
            assignmentRepository.findByShipmentIdIn(ids).forEach(a -> assignments.put(a.getShipmentId(), a));
        }
        Map<String, UUID> users = LegacyShipmentImportService.usersByEmail(em, companyId, plans.stream()
                .map(p -> p.r().deliveryPerson()).filter(Objects::nonNull).map(LegacyStatusCheckService::email)
                .collect(Collectors.toSet()));

        for (Plan p : plans) {
            Shipment s = p.shipment();
            ShipmentStatus previous = s.getStatus();
            ShipmentStatus target = p.line().sheetStatus();
            if (p.branchId() != null && target != ShipmentStatus.CANCELLED) {
                if (s.getDeliveryBranchId() == null) s.setDeliveryBranchId(p.branchId());
                s.setCurrentLocationId(p.branchId());
                s.setNextLocationId(null);
            }
            s.setStatus(target);
            if (target == ShipmentStatus.OUT_FOR_DELIVERY || target == ShipmentStatus.DELIVERED) {
                s.setUndeliveredOpen(false);
                // Booked here: left unapproved, so approving its POD later still credits the delivery commission.
                if (target == ShipmentStatus.DELIVERED && s.getLegacyOrderId() != null) s.setPodApproved(true);
                UUID userId = p.r().deliveryPerson() == null ? null : users.get(email(p.r().deliveryPerson()));
                DeliveryAssignment existing = assignments.get(s.getId());
                if (existing != null && previous != ShipmentStatus.OUT_FOR_DELIVERY) {
                    // Left from an earlier attempt: this is a new run, not that DRS.
                    Instant before = existing.getAssignedAt();
                    LocalDateTime out = LegacySheet.dateTime(p.r().outscanDate());
                    existing.reassign(userId, null, null, p.branchId());
                    existing.setDrsNumber(null);
                    // The sheet's own dates, so a delivery made days ago is not dated today.
                    if (out != null) existing.setAssignedAt(out.atZone(INDIA).toInstant());
                    else if (target == ShipmentStatus.DELIVERED && before != null) existing.setAssignedAt(before);
                }
                assignmentRepository.save(LegacyShipmentImportService.assignment(companyId, s, p.r(), target, p.branchId(), userId, existing));
            }
            shipmentRepository.save(s);
            historyRepository.save(LegacyShipmentImportService.historyRow(companyId, s, previous, target, p.branchId(),
                    "Updated by the old software status check (status \"" + p.r().status().trim() + "\")"));
        }
    }

    // ------------------------------------------------------------------ lookups

    private Map<String, Set<Shipment>> shipmentsByNumber(UUID companyId, Set<String> numbers) {
        Map<String, Set<Shipment>> out = new HashMap<>();
        for (List<String> chunk : LegacyShipmentImportService.chunks(numbers)) {
            List<Shipment> found = em.createQuery("select s from Shipment s where s.companyId = :c and (s.shipmentNumber in :n "
                            + "or s.trackingNumber in :n or s.legacyOrderId in :n)", Shipment.class)
                    .setParameter("c", companyId).setParameter("n", chunk).getResultList();
            for (Shipment s : found) {
                for (String number : new String[]{s.getShipmentNumber(), s.getTrackingNumber(), s.getLegacyOrderId()}) {
                    if (number != null) out.computeIfAbsent(key(number), k -> new LinkedHashSet<>()).add(s);
                }
            }
        }
        return out;
    }

    private static UUID company() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException("No company is bound to this request."));
    }

    /** The database compares numbers without regard to case, so the sheet is matched the same way. */
    private static String key(String number) {
        return number.trim().toUpperCase(Locale.ROOT);
    }

    private static String email(String s) {
        return s.trim().toLowerCase(Locale.ROOT);
    }
}
