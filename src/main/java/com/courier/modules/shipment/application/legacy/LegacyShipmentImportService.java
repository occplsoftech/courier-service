package com.courier.modules.shipment.application.legacy;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchStatus;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.master.domain.MasterDataCriteria;
import com.courier.modules.master.domain.MasterDataEntity;
import com.courier.modules.master.domain.MasterDataSpecifications;
import com.courier.modules.master.domain.MasterStatus;
import com.courier.modules.master.domain.PackageTypeRepository;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.shipment.application.legacy.LegacySheet.OldRow;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.DeliveryProof;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.modules.shipment.domain.ShipmentType;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Import old shipments (owner, 2026-11-29): brings the old software's shipment export into this system as live
 * shipments, so they can be worked on here (scanned, delivered, tracked).
 * <ul>
 *   <li>Status: pending for inscan → BOOKED, pending for outscan → IN_SCAN at the branch (ready for a DRS),
 *       delivery → OUT_FOR_DELIVERY (with a delivery assignment; the rider when the old delivery person's e-mail is a
 *       user here), delivered → DELIVERED (with the proof), cancelled → CANCELLED.</li>
 *   <li>The old Order ID becomes the AWB (shipment and tracking number) and is kept as {@code legacy_order_id}:
 *       uploading again moves an imported shipment's status on (never back, and never one already moved on here);
 *       nothing is added twice.</li>
 *   <li>Branch: matched by name; the admin picks ours for an old branch name that does not match.
 *       Customer: linked to the business customer of the same name, otherwise kept as the consignor only.</li>
 *   <li>No money moves: no wallet debit, no payment, no commission; the old Rate − Discount is kept as the amount for
 *       reference; the customer invoice and the nightly booking summary e-mail leave these shipments out.</li>
 *   <li>Weight is read in grams (the old export's unit); Chargeable Weight in kg.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LegacyShipmentImportService {

    private static final String COMPANY_ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final int MAX_ISSUES = 300;

    public enum Action { CREATE, UPDATE, UNCHANGED, ERROR }

    public record PlannedRow(int row, String orderId, String customer, String consignee, String destination,
                             String oldStatus, ShipmentStatus status, String branch, Action action, String message) {
    }

    public record BranchMatch(String oldName, int rows, UUID branchId, String branchName) {
    }

    public record NameCount(String name, int rows) {
    }

    public record OurBranch(UUID id, String code, String name) {
    }

    public record Report(boolean applied, int rows, int create, int update, int unchanged, int errors,
                         Map<String, Integer> byStatus, List<BranchMatch> branches, List<OurBranch> ourBranches,
                         List<NameCount> unmatchedCustomers, List<PlannedRow> lines) {
    }

    private final EntityManager em;
    private final BranchRepository branchRepository;
    private final ServiceTypeRepository serviceTypes;
    private final PaymentModeRepository paymentModes;
    private final PackageTypeRepository packageTypes;
    private final ShipmentRepository shipmentRepository;
    private final ShipmentChargeRepository chargeRepository;
    private final ShipmentStatusHistoryRepository historyRepository;
    private final DeliveryAssignmentRepository assignmentRepository;

    /** A blank sheet to fill: every column read, two sample rows, and the values understood. */
    @PreAuthorize(COMPANY_ADMIN)
    public byte[] template() {
        return LegacySheet.template();
    }

    /** What the upload would do, row by row; saves nothing. */
    @Transactional(readOnly = true)
    @PreAuthorize(COMPANY_ADMIN)
    public Report preview(InputStream file, Map<String, UUID> branchChoices) throws IOException {
        Context ctx = context(LegacySheet.read(file), branchChoices);
        return report(ctx, false);
    }

    /** Imports the rows without errors (new ones added, imported ones moved on); rows with errors are skipped. */
    @Transactional
    @PreAuthorize(COMPANY_ADMIN)
    public Report apply(InputStream file, Map<String, UUID> branchChoices) throws IOException {
        Context ctx = context(LegacySheet.read(file), branchChoices);
        for (Plan p : ctx.plans) {
            if (p.action == Action.CREATE) create(ctx, p);
            else if (p.action == Action.UPDATE) advance(ctx, p);
        }
        Report r = report(ctx, true);
        log.info("Old-software import in company {}: {} added, {} updated, {} unchanged, {} with errors",
                ctx.companyId, r.create(), r.update(), r.unchanged(), r.errors());
        return r;
    }

    // ------------------------------------------------------------------ planning

    /** One row, worked out. */
    static final class Plan {
        final OldRow r;
        Action action;
        String message;
        ShipmentStatus status;
        Branch branch;
        UUID customerId;
        UUID serviceTypeId;
        UUID paymentModeId;
        UUID packageTypeId;
        ShipmentType shipmentType;
        UUID deliveryUserId;
        Shipment existing;

        Plan(OldRow r) {
            this.r = r;
        }

        Plan error(String m) {
            action = Action.ERROR;
            message = m;
            return this;
        }
    }

    private static final class Context {
        UUID companyId;
        List<Branch> branches;
        Map<String, Branch> branchByOldName = new LinkedHashMap<>();
        Map<String, Integer> oldBranchRows = new LinkedHashMap<>();
        Map<String, Integer> unmatchedCustomers = new LinkedHashMap<>();
        List<Plan> plans = new ArrayList<>();
    }

    private Context context(List<OldRow> rows, Map<String, UUID> branchChoices) {
        Context ctx = new Context();
        ctx.companyId = CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request."));
        if (rows.isEmpty()) {
            throw new BusinessRuleException("The sheet has no shipments.");
        }
        ctx.branches = branchRepository.findAllByCompanyIdAndStatusOrderByBranchCodeAsc(ctx.companyId, BranchStatus.ACTIVE);
        Map<UUID, Branch> branchById = ctx.branches.stream().collect(Collectors.toMap(Branch::getId, Function.identity()));
        Map<String, UUID> choices = new HashMap<>();
        (branchChoices == null ? Map.<String, UUID>of() : branchChoices).forEach((k, v) -> {
            if (k != null && v != null) choices.put(norm(k), v);
        });
        for (OldRow r : rows) {
            if (r.branch() == null) continue;
            ctx.oldBranchRows.merge(r.branch().trim(), 1, Integer::sum);
        }
        for (String old : ctx.oldBranchRows.keySet()) {
            UUID chosen = choices.get(norm(old));
            Branch b = chosen != null ? branchById.get(chosen) : matchBranch(old, ctx.branches);
            if (chosen != null && b == null) {
                throw new BusinessRuleException("The branch chosen for \"" + old + "\" is not an active branch.");
            }
            if (b != null) ctx.branchByOldName.put(old, b);
        }

        Map<String, UUID> customers = businessCustomers(ctx.companyId);
        Map<String, UUID> services = codes(serviceTypes.findAll(MasterDataSpecifications.matching(
                MasterDataCriteria.none().withCompanyId(ctx.companyId))));
        Map<String, UUID> payments = codes(paymentModes.findAll(MasterDataSpecifications.matching(
                MasterDataCriteria.none().withCompanyId(ctx.companyId))));
        Map<String, UUID> packages = codes(packageTypes.findAll(MasterDataSpecifications.matching(
                MasterDataCriteria.none().withCompanyId(ctx.companyId))));
        Set<String> ids = rows.stream().map(OldRow::orderId).filter(java.util.Objects::nonNull).map(String::trim)
                .collect(Collectors.toSet());
        Map<String, Shipment> imported = importedShipments(ctx.companyId, ids);
        Set<String> taken = numbersTakenHere(ctx.companyId, ids);
        Map<String, UUID> users = usersByEmail(em, ctx.companyId, rows.stream().map(OldRow::deliveryPerson)
                .filter(java.util.Objects::nonNull).map(e -> e.trim().toLowerCase(Locale.ROOT)).collect(Collectors.toSet()));

        Set<String> seen = new HashSet<>();
        for (OldRow r : rows) {
            Plan p = new Plan(r);
            ctx.plans.add(p);
            String id = r.orderId() == null ? null : r.orderId().trim();
            if (id == null) { p.error("No Order ID."); continue; }
            if (id.length() > 30) { p.error("Order ID longer than 30 characters."); continue; }
            if (!seen.add(id)) { p.error("Order ID " + id + " is twice in this sheet."); continue; }
            p.status = status(r.status());
            if (p.status == null) { p.error("Unknown status \"" + r.status() + "\"."); continue; }
            if (r.branch() == null) { p.error("No branch."); continue; }
            p.branch = ctx.branchByOldName.get(r.branch().trim());
            if (p.branch == null) { p.error("Choose our branch for the old branch \"" + r.branch().trim() + "\"."); continue; }

            Shipment existing = imported.get(id);
            if (existing != null) {
                p.existing = existing;
                ShipmentStatus now = existing.getStatus();
                if (now == p.status) {
                    p.action = Action.UNCHANGED;
                    p.message = "Already imported.";
                } else if (rank(now) >= 0 && rank(p.status) > rank(now)) {
                    p.action = Action.UPDATE;
                    p.message = "Status " + label(now) + " → " + label(p.status) + ".";
                    p.deliveryUserId = r.deliveryPerson() == null ? null
                            : users.get(r.deliveryPerson().trim().toLowerCase(Locale.ROOT));
                } else {
                    p.action = Action.UNCHANGED;
                    p.message = "Already imported; it is " + label(now) + " here.";
                }
                continue;
            }
            if (taken.contains(id)) { p.error("AWB " + id + " is already used by a shipment booked here."); continue; }
            if (LegacySheet.date(r.invoiceDate()) == null) { p.error("Invoice Date \"" + r.invoiceDate() + "\" is not a date."); continue; }
            if (!pincode(r.fromPincode())) { p.error("From Pincode \"" + r.fromPincode() + "\" is not 6 digits."); continue; }
            if (!pincode(r.toPincode())) { p.error("To Pincode \"" + r.toPincode() + "\" is not 6 digits."); continue; }
            if (r.customerName() == null) { p.error("No Customer Name."); continue; }
            if (r.consigneeName() == null) { p.error("No Consignee Name."); continue; }
            String payCode = paymentCode(r.paymentMethod());
            p.paymentModeId = payCode == null ? null : payments.get(payCode);
            if (p.paymentModeId == null) { p.error("Payment Method \"" + r.paymentMethod() + "\" has no payment mode here."); continue; }
            p.serviceTypeId = service(r.modeOfDelivery(), services);
            if (p.serviceTypeId == null) { p.error("Mode of Delivery \"" + r.modeOfDelivery() + "\" has no service type here."); continue; }
            p.shipmentType = document(r.parcelType()) ? ShipmentType.DOCUMENT : ShipmentType.NON_DOCUMENT;
            p.packageTypeId = packageType(r.parcelType(), r.packageDescription(), packages);
            p.customerId = customers.get(norm(r.customerName()));
            if (p.customerId == null) ctx.unmatchedCustomers.merge(r.customerName().trim(), 1, Integer::sum);
            p.deliveryUserId = r.deliveryPerson() == null ? null : users.get(r.deliveryPerson().trim().toLowerCase(Locale.ROOT));
            p.action = Action.CREATE;
        }
        return ctx;
    }

    private Report report(Context ctx, boolean applied) {
        Map<String, Integer> byStatus = new LinkedHashMap<>();
        int create = 0, update = 0, unchanged = 0, errors = 0;
        List<PlannedRow> lines = new ArrayList<>();
        for (Plan p : ctx.plans) {
            switch (p.action) {
                case CREATE -> create++;
                case UPDATE -> update++;
                case UNCHANGED -> unchanged++;
                case ERROR -> errors++;
            }
            if (p.action != Action.ERROR) byStatus.merge(label(p.status), 1, Integer::sum);
            OldRow r = p.r;
            lines.add(new PlannedRow(r.rowNumber(), r.orderId(), r.customerName(), r.consigneeName(),
                    r.deliveryCity() == null ? r.toPincode() : r.deliveryCity().trim(), r.status(), p.status,
                    p.branch == null ? r.branch() : p.branch.getBranchName(), p.action, p.message));
        }
        List<BranchMatch> branches = ctx.oldBranchRows.entrySet().stream().map(e -> {
            Branch b = ctx.branchByOldName.get(e.getKey());
            return new BranchMatch(e.getKey(), e.getValue(), b == null ? null : b.getId(), b == null ? null : b.getBranchName());
        }).toList();
        List<OurBranch> ours = ctx.branches.stream().map(b -> new OurBranch(b.getId(), b.getBranchCode(), b.getBranchName())).toList();
        List<NameCount> unmatched = ctx.unmatchedCustomers.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .map(e -> new NameCount(e.getKey(), e.getValue())).toList();
        return new Report(applied, ctx.plans.size(), create, update, unchanged, errors, byStatus, branches, ours,
                unmatched, lines.size() > 5000 ? lines.subList(0, 5000) : lines);
    }

    // ------------------------------------------------------------------ writing

    private void create(Context ctx, Plan p) {
        OldRow r = p.r;
        String id = r.orderId().trim();
        UUID branchId = p.branch.getId();
        BigDecimal actual = grams(r.weight());
        BigDecimal cw = LegacySheet.number(r.chargeableWeight());
        // A parcel's is kept at the next full kg, as for every booking; a document keeps its grams.
        BigDecimal chargeable = com.courier.modules.pricing.domain.ChargeableWeightCalculator.charged(
                cw != null && cw.compareTo(actual) > 0 ? cw.setScale(3, RoundingMode.HALF_UP) : actual,
                p.shipmentType == ShipmentType.DOCUMENT);
        BigDecimal invoiceValue = positive(LegacySheet.number(r.invoiceValue()));
        Integer pieces = LegacySheet.number(r.noOfParcels()) == null ? 1
                : Math.max(1, LegacySheet.number(r.noOfParcels()).intValue());
        boolean booked = p.status == ShipmentStatus.BOOKED;

        Shipment s = Shipment.builder()
                .shipmentNumber(id)
                .trackingNumber(id)
                .legacyOrderId(id)
                .bookedVia(com.courier.modules.shipment.domain.BookedVia.OLD_SOFTWARE)
                .bookingDate(LegacySheet.date(r.invoiceDate()))
                .bookingBranchId(branchId)
                .deliveryBranchId(booked ? null : branchId)
                .currentLocationId(branchId)
                .fromCity(cut(trim(r.pickupCity()), 120))
                .toCity(cut(trim(r.deliveryCity()), 120))
                .pickupPincode(r.fromPincode().trim())
                .deliveryPincode(r.toPincode().trim())
                .businessCustomerId(p.customerId)
                .senderName(cut(r.customerName().trim(), 150))
                .senderAddress(cut(firstOf(address(r.pickupAddress()), trim(r.pickupCity()), "-"), 500))
                .senderContact(cut(firstOf(trim(r.pickupContact()), "-"), 20))
                .receiverName(cut(r.consigneeName().trim(), 150))
                .receiverAddress(cut(firstOf(address(r.deliveryAddress()), trim(r.deliveryCity()), "-"), 500))
                .receiverContact(cut(firstOf(trim(r.deliveryContact()), "-"), 20))
                .serviceTypeId(p.serviceTypeId)
                .packageTypeId(p.packageTypeId)
                .paymentModeId(p.paymentModeId)
                .shipmentType(p.shipmentType)
                .actualWeight(actual)
                .volumetricWeight(BigDecimal.ZERO)
                .chargeableWeight(chargeable)
                .declaredValue(invoiceValue == null ? BigDecimal.ONE : invoiceValue)
                .invoiceValue(invoiceValue)
                .numberOfPackages(pieces)
                .status(p.status)
                .remarks(cut(remarks(r), 500))
                .forwarderNumber(cut(trim(r.forwardingNumber() == null ? null : r.forwardingNumber().replaceAll("\\s+", "")), 60))
                .commissionCredited(true)
                .podApproved(p.status == ShipmentStatus.DELIVERED)
                .build();
        s.applyInvariants();
        Shipment saved = shipmentRepository.save(s);

        ShipmentCharge charge = ShipmentCharge.builder().build();
        charge.setCompanyId(ctx.companyId);
        charge.setShipmentId(saved.getId());
        BigDecimal amount = amount(r.rate(), r.discount());
        charge.setFreight(amount);
        charge.setNetAmount(amount);
        chargeRepository.save(charge);

        if (p.status == ShipmentStatus.OUT_FOR_DELIVERY || p.status == ShipmentStatus.DELIVERED) {
            assignmentRepository.save(assignment(ctx.companyId, saved, p.r, p.status, p.branch.getId(), p.deliveryUserId, null));
        }
        history(ctx, saved, null, p.status, booked ? null : branchId,
                "Imported from the old software (Order ID " + id + ", status \"" + trim(r.status()) + "\")");
    }

    private void advance(Context ctx, Plan p) {
        Shipment s = p.existing;
        ShipmentStatus previous = s.getStatus();
        UUID branchId = p.branch.getId();
        if (s.getDeliveryBranchId() == null) s.setDeliveryBranchId(branchId);
        s.setCurrentLocationId(branchId);
        s.setStatus(p.status);
        if (p.status == ShipmentStatus.DELIVERED) s.setPodApproved(true);
        shipmentRepository.save(s);
        if (p.status == ShipmentStatus.OUT_FOR_DELIVERY || p.status == ShipmentStatus.DELIVERED) {
            assignmentRepository.save(assignment(ctx.companyId, s, p.r, p.status, branchId, p.deliveryUserId,
                    assignmentRepository.findByShipmentIdWithinCompany(s.getId(), ctx.companyId).orElse(null)));
        }
        history(ctx, s, previous, p.status, branchId,
                "Updated from the old software (status \"" + trim(p.r.status()) + "\")");
    }

    /** The delivery assignment of a shipment the sheet says is out for delivery or delivered; the caller saves it. */
    static DeliveryAssignment assignment(UUID companyId, Shipment s, OldRow r, ShipmentStatus status, UUID branchId,
                                         UUID deliveryUserId, DeliveryAssignment existing) {
        DeliveryAssignment a = existing;
        if (a == null) {
            a = DeliveryAssignment.builder().build();
            a.setCompanyId(companyId);
            a.setShipmentId(s.getId());
            a.setDeliveryBranchId(branchId);
            a.setDeliveryUserId(deliveryUserId);
            LocalDateTime out = LegacySheet.dateTime(r.outscanDate());
            a.setAssignedAt(out == null ? Instant.now() : out.atZone(INDIA).toInstant());
            if (deliveryUserId == null && r.deliveryPerson() != null) {
                a.setDeliveryRemarks(cut("Old delivery person: " + r.deliveryPerson().trim(), 500));
            }
            a.setStatus(DeliveryAssignmentStatus.ASSIGNED);
        }
        if (status == ShipmentStatus.DELIVERED && a.getStatus() != DeliveryAssignmentStatus.DELIVERED) {
            LocalDate on = LegacySheet.date(r.updationDate());
            Instant at = on == null ? Instant.now() : on.atTime(12, 0).atZone(INDIA).toInstant();
            if (a.getAssignedAt() != null && at.isBefore(a.getAssignedAt())) at = a.getAssignedAt();
            if (at.isAfter(Instant.now())) at = Instant.now();
            a.setStatus(DeliveryAssignmentStatus.DELIVERED);
            a.setDeliveredAt(at);
            a.setProofType(proof(r.proof()));
        }
        return a;
    }

    private void history(Context ctx, Shipment s, ShipmentStatus previous, ShipmentStatus status, UUID branchId, String remarks) {
        historyRepository.save(historyRow(ctx.companyId, s, previous, status, branchId, remarks));
    }

    static ShipmentStatusHistory historyRow(UUID companyId, Shipment s, ShipmentStatus previous, ShipmentStatus status,
                                            UUID branchId, String remarks) {
        ShipmentStatusHistory h = ShipmentStatusHistory.builder()
                .shipmentId(s.getId())
                .branchId(branchId)
                .status(status)
                .previousStatus(previous)
                .remarks(cut(remarks, 500))
                .changedBy(SecurityUtils.getCurrentUserId().orElse(null))
                .changedAt(Instant.now())
                .build();
        h.setCompanyId(companyId);
        return h;
    }

    // ------------------------------------------------------------------ lookups

    private Map<String, UUID> businessCustomers(UUID companyId) {
        List<Customer> list = em.createQuery("select c from Customer c where c.companyId = :c and c.customerType = :t",
                        Customer.class)
                .setParameter("c", companyId).setParameter("t", CustomerType.BUSINESS).getResultList();
        Map<String, UUID> out = new HashMap<>();
        for (Customer c : list) {
            String n = norm(c.displayName());
            if (!n.isEmpty()) out.putIfAbsent(n, c.getId());
        }
        return out;
    }

    static Map<String, UUID> usersByEmail(EntityManager em, UUID companyId, Set<String> emails) {
        Map<String, UUID> out = new HashMap<>();
        for (List<String> chunk : chunks(emails)) {
            List<Object[]> rows = em.createQuery("select lower(u.email), u.id from User u where u.companyId = :c "
                            + "and lower(u.email) in :e", Object[].class)
                    .setParameter("c", companyId).setParameter("e", chunk).getResultList();
            for (Object[] r : rows) out.putIfAbsent((String) r[0], (UUID) r[1]);
        }
        return out;
    }

    private Map<String, Shipment> importedShipments(UUID companyId, Set<String> ids) {
        Map<String, Shipment> out = new HashMap<>();
        for (List<String> chunk : chunks(ids)) {
            em.createQuery("select s from Shipment s where s.companyId = :c and s.legacyOrderId in :ids", Shipment.class)
                    .setParameter("c", companyId).setParameter("ids", chunk).getResultList()
                    .forEach(s -> out.put(s.getLegacyOrderId(), s));
        }
        return out;
    }

    private Set<String> numbersTakenHere(UUID companyId, Set<String> ids) {
        Set<String> out = new HashSet<>();
        for (List<String> chunk : chunks(ids)) {
            List<Object[]> rows = em.createQuery("select s.trackingNumber, s.shipmentNumber from Shipment s "
                            + "where s.companyId = :c and s.legacyOrderId is null "
                            + "and (s.trackingNumber in :ids or s.shipmentNumber in :ids)", Object[].class)
                    .setParameter("c", companyId).setParameter("ids", chunk).getResultList();
            for (Object[] r : rows) {
                out.add((String) r[0]);
                out.add((String) r[1]);
            }
        }
        return out;
    }

    static <T> List<List<T>> chunks(Collection<T> all) {
        List<T> list = new ArrayList<>(all);
        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i += 500) out.add(list.subList(i, Math.min(list.size(), i + 500)));
        return out;
    }

    private static Map<String, UUID> codes(List<? extends MasterDataEntity> list) {
        Map<String, UUID> out = new HashMap<>();
        for (MasterDataEntity m : list) {
            if (m.getStatus() != null && m.getStatus() != MasterStatus.ACTIVE) continue;
            out.putIfAbsent(norm(m.getCode()), m.getId());
            out.putIfAbsent("name:" + norm(m.getName()), m.getId());
        }
        return out;
    }

    // ------------------------------------------------------------------ mapping (package-private for tests)

    /** The old status in our words; null when unknown. */
    static ShipmentStatus status(String old) {
        String s = old == null ? "" : old.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return switch (s) {
            case "pending for inscan", "pending inscan", "booked" -> ShipmentStatus.BOOKED;
            case "pending for outscan", "pending outscan", "inscan", "in scan" -> ShipmentStatus.IN_SCAN;
            case "delivery", "out for delivery", "outscan", "out scan" -> ShipmentStatus.OUT_FOR_DELIVERY;
            case "delivered" -> ShipmentStatus.DELIVERED;
            case "cancel", "cancelled", "canceled" -> ShipmentStatus.CANCELLED;
            default -> null;
        };
    }

    /** Order of the statuses an import can set; -1 for the ones it never moves a shipment out of. */
    static int rank(ShipmentStatus s) {
        return switch (s) {
            case BOOKED -> 0;
            case IN_SCAN -> 1;
            case OUT_FOR_DELIVERY -> 2;
            case DELIVERED, CANCELLED -> 3;
            default -> -1;
        };
    }

    static String paymentCode(String method) {
        String m = method == null ? "" : method.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return switch (m) {
            case "credit", "tbb", "tobebilled" -> "tbb";
            case "cash", "upi", "paid", "online", "card", "gpay", "phonepe" -> "paid";
            case "topay" -> "topay";
            case "cod", "cashondelivery" -> "cod";
            default -> null;
        };
    }

    static UUID service(String mode, Map<String, UUID> services) {
        String m = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        List<String> wanted;
        if (m.contains("premium")) wanted = List.of("prm", "premium", "name:premium");
        else if (m.contains("air") && m.contains("cargo")) wanted = List.of("aircargo", "name:aircargo");
        else if (m.contains("cargo")) wanted = List.of("surfacecargo", "name:surfacecargo");
        else if (m.contains("air")) wanted = List.of("air", "name:air");
        else if (m.isEmpty() || m.contains("surface")) wanted = List.of("srf", "surface", "name:surface");
        else wanted = List.of(norm(m), "name:" + norm(m));
        for (String w : wanted) {
            UUID id = services.get(w);
            if (id != null) return id;
        }
        return null;
    }

    static boolean document(String parcelType) {
        return parcelType != null && parcelType.trim().toLowerCase(Locale.ROOT).startsWith("doc");
    }

    static UUID packageType(String parcelType, String description, Map<String, UUID> packages) {
        String d = description == null ? "" : description.toLowerCase(Locale.ROOT);
        List<String> wanted = d.contains("laptop") ? List.of("laptop", "name:laptop")
                : document(parcelType) ? List.of("document", "doc", "name:document")
                : List.of("nondoc", "nondocument", "name:nondocument", "parcel", "package");
        for (String w : wanted) {
            UUID id = packages.get(w);
            if (id != null) return id;
        }
        return null;
    }

    static DeliveryProof proof(String old) {
        String p = old == null ? "" : old.trim().toLowerCase(Locale.ROOT);
        if (p.contains("stamp")) return DeliveryProof.STAMP_AND_SIGN;
        if (p.contains("sign")) return DeliveryProof.SIGNATURE;
        if (p.contains("drop")) return DeliveryProof.DROP;
        return null;
    }

    /** The old export's weight is in grams: 100 → 0.100 kg; at least 0.001 kg. */
    static BigDecimal grams(String weight) {
        BigDecimal g = LegacySheet.number(weight);
        BigDecimal kg = g == null ? BigDecimal.ZERO : g.divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP);
        return kg.signum() > 0 ? kg : new BigDecimal("0.001");
    }

    static BigDecimal amount(String rate, String discount) {
        BigDecimal r = LegacySheet.number(rate);
        BigDecimal d = LegacySheet.number(discount);
        BigDecimal a = (r == null ? BigDecimal.ZERO : r).subtract(d == null ? BigDecimal.ZERO : d);
        return a.signum() > 0 ? a.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
    }

    /** Our branch for an old branch name: same name (ignoring "Branch", case, spaces and punctuation), else the one
     *  branch whose name or code contains it (or is contained in it); null when none or more than one. */
    static Branch matchBranch(String old, List<Branch> branches) {
        String o = branchKey(old);
        if (o.isEmpty()) return null;
        for (Branch b : branches) {
            if (o.equals(branchKey(b.getBranchName())) || o.equals(branchKey(b.getBranchCode()))) return b;
        }
        List<Branch> close = branches.stream().filter(b -> {
            String n = branchKey(b.getBranchName());
            return n.length() >= 4 && o.length() >= 4 && (n.contains(o) || o.contains(n));
        }).toList();
        return close.size() == 1 ? close.get(0) : null;
    }

    private static String branchKey(String s) {
        return norm(s).replaceAll("branch$", "").replaceAll("^branch", "");
    }

    static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    static String remarks(OldRow r) {
        List<String> parts = new ArrayList<>();
        parts.add("Old software Order ID " + r.orderId().trim());
        if (r.referenceId() != null) parts.add("Ref " + r.referenceId().trim());
        if (r.packageDescription() != null) parts.add("Contents: " + r.packageDescription().trim());
        return String.join("; ", parts);
    }

    private static String address(String s) {
        if (s == null) return null;
        String a = s.replace("\r", "").replaceAll("\\s*\\n\\s*", ", ").replaceAll("\\s{2,}", " ").trim();
        return a.isEmpty() ? null : a;
    }

    private static boolean pincode(String s) {
        return s != null && s.trim().matches("\\d{6}");
    }

    private static BigDecimal positive(BigDecimal v) {
        return v != null && v.signum() > 0 ? v : null;
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String firstOf(String... values) {
        for (String v : values) if (v != null && !v.isBlank()) return v;
        return null;
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    static String label(ShipmentStatus s) {
        return switch (s) {
            case BOOKED -> "Booked";
            case IN_SCAN -> "In-scanned";
            case OUT_FOR_DELIVERY -> "Out for delivery";
            case DELIVERED -> "Delivered";
            case CANCELLED -> "Cancelled";
            default -> s.name();
        };
    }
}
