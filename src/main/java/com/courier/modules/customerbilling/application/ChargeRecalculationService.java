package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.ApprovalStatus;
import com.courier.modules.customerbilling.domain.ChargeRecalculationRun;
import com.courier.modules.customerbilling.domain.ChargeRecalculationRunLine;
import com.courier.modules.customerbilling.domain.ChargeRecalculationRunLineRepository;
import com.courier.modules.customerbilling.domain.ChargeRecalculationRunRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLineRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceRepository;
import com.courier.modules.customerbilling.domain.InvoiceSource;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.application.ShipmentService.ChargeRecalculation;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.lookup.LookupRun;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Business Customer → Recalculate charges: credit bookings made before the customer's rate card or Charges Master was
 * set up are priced again from what is on file now (see {@link ShipmentService#recalculateCreditCharges}).
 *
 * <p>The accounting rule: a charge changes freely only while it is provisional. A shipment not yet invoiced is
 * re-priced directly. One on a pending-approval invoice (never e-mailed, never reported) is re-priced and its invoice
 * cancelled and raised again with exactly the same shipments; the cancelled number is kept, not reused, and the two
 * point at each other in their remarks. One on an approved invoice is not touched: it needs a debit or credit note.
 * Every run is kept with its reason and one line per shipment (V270). {@code COMPANY_ADMIN} only.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChargeRecalculationService {

    /** The longest booking period one run may cover, and the most shipments it may hold. */
    static final int MAX_DAYS = 366;
    static final int MAX_SHIPMENTS = 2000;

    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    private final ShipmentService shipmentService;
    private final CustomerBillingService billingService;
    private final CustomerInvoiceGenerator generator;
    private final CustomerInvoiceRepository invoices;
    private final CustomerInvoiceLineRepository invoiceLines;
    private final ChargeRecalculationRunRepository runs;
    private final ChargeRecalculationRunLineRepository runLines;

    @PersistenceContext
    private EntityManager em;

    /** The invoice a shipment is on, if any. */
    public record InvoiceRef(UUID id, String number, boolean approved) {
    }

    /** One shipment of a preview or a run. {@code invoice} null = not invoiced. */
    public record Row(ChargeRecalculation shipment, InvoiceRef invoice) {
        /** A shipment on an approved invoice is not re-priced: the invoice went to the customer. Its new amount still shows. */
        Row withInvoiceRule() {
            if (invoice == null || !invoice.approved() || ChargeRecalculation.SKIPPED.equals(shipment.outcome())
                    || ChargeRecalculation.UNCHANGED.equals(shipment.outcome())) {
                return this;
            }
            ChargeRecalculation s = shipment;
            return new Row(new ChargeRecalculation(s.shipmentId(), s.shipmentNumber(), s.bookingDate(), s.status(),
                    s.previousNet(), s.newNet(), ChargeRecalculation.SKIPPED,
                    "On approved invoice %s, already sent to the customer: it needs a debit or credit note, not a change."
                            .formatted(invoice.number()), s.notes(), s.parts()), invoice);
        }
    }

    public record Totals(int shipments, int changes, int skipped, BigDecimal previousTotal, BigDecimal newTotal,
                         BigDecimal difference) {
    }

    public record Preview(UUID customerId, LocalDate from, LocalDate to, List<Row> rows, Totals totals,
                          List<String> pendingInvoices) {
    }

    public record RunSummary(ChargeRecalculationRun run, String runByName) {
    }

    public record RunView(ChargeRecalculationRun run, String runByName, List<ChargeRecalculationRunLine> lines) {
    }

    /**
     * What a run may change. {@code EVERYTHING}: today's rate card, charges and GST. {@code ROUND_OFF}: only what rounding the
     * weight up changes ({@link ShipmentService#recalculateForRoundOff}). {@code ODA}: only the ODA charge and its GST
     * ({@link ShipmentService#recalculateForOda}).
     */
    public enum Scope {
        EVERYTHING, ROUND_OFF, ODA
    }

    /**
     * What a run would do, written nowhere: each credit booking of the customer in the booking period, its amount now
     * and after, and the invoice it is on. Not one transaction: a booking that cannot be priced (no rate) is reported
     * on its own row and the others still show. {@code scope}: what may change.
     */
    @PreAuthorize(ADMIN)
    public Preview preview(UUID customerId, LocalDate from, LocalDate to, Scope scope) {
        UUID company = requireCompany();
        List<UUID> ids = shipmentsOf(company, customerId, from, to);
        Map<UUID, InvoiceRef> onInvoice = invoicesOf(company, ids);
        List<Row> rows = LookupRun.during(() -> ids.stream()
                .map(id -> new Row(priceSafely(id, scope), onInvoice.get(id)).withInvoiceRule()).toList());
        Set<String> pending = new LinkedHashSet<>();
        for (Row r : rows) {
            if (ChargeRecalculation.CHANGES.equals(r.shipment().outcome()) && r.invoice() != null) {
                pending.add(r.invoice().number());
            }
        }
        return new Preview(customerId, from, to, rows, totals(rows), List.copyOf(pending));
    }

    /**
     * Re-prices the chosen shipments (all that would change when {@code shipmentIds} is empty) in one transaction: all
     * or nothing. Pending invoices holding a changed shipment are cancelled and raised again; approved ones are left.
     */
    @Transactional
    @PreAuthorize(ADMIN)
    public RunView apply(UUID customerId, LocalDate from, LocalDate to, Collection<UUID> shipmentIds, String reason, Scope scope) {
        UUID company = requireCompany();
        String why = reason == null ? "" : reason.trim().replaceAll("\\s+", " ");
        if (why.length() < 5) {
            throw new BusinessRuleException("Give the reason for this recalculation (for example: rate card set up late, agreed from 01-Dec).");
        }
        if (why.length() > 500) {
            throw new BusinessRuleException("The reason can be at most 500 characters.");
        }
        List<UUID> inPeriod = shipmentsOf(company, customerId, from, to);
        Set<UUID> chosen = shipmentIds == null || shipmentIds.isEmpty() ? null : new HashSet<>(shipmentIds);
        if (chosen != null && !new HashSet<>(inPeriod).containsAll(chosen)) {
            throw new BusinessRuleException("Some of the chosen shipments are not this customer's bookings in that period. Preview again.");
        }
        List<UUID> ids = chosen == null ? inPeriod : inPeriod.stream().filter(chosen::contains).toList();
        Map<UUID, InvoiceRef> onInvoice = invoicesOf(company, ids);

        // 1. What would change: a booking that cannot be priced stops the whole run (fix the rate card, preview again).
        Map<UUID, Row> planned = LookupRun.during(() -> {
            Map<UUID, Row> plan = new LinkedHashMap<>();
            for (UUID id : ids) {
                ChargeRecalculation r;
                try {
                    r = price(id, false, why, scope);
                } catch (BusinessRuleException e) {
                    throw new BusinessRuleException("Shipment %s cannot be priced: %s Fix it, or untick it, and preview again."
                            .formatted(numberOf(id), e.getMessage()));
                }
                plan.put(id, new Row(r, onInvoice.get(id)).withInvoiceRule());
                letGo();
            }
            return plan;
        });

        // 2. Cancel each pending invoice holding a shipment that changes, remembering all of its shipments.
        Map<UUID, Set<UUID>> cancelled = new LinkedHashMap<>();
        Map<UUID, CustomerInvoice> cancelledInvoices = new HashMap<>();
        // Shipments on those invoices that are not re-priced (unticked, or no change) still move to the new invoice.
        Map<UUID, CustomerInvoiceLine> carried = new LinkedHashMap<>();
        for (Row r : planned.values()) {
            InvoiceRef inv = r.invoice();
            if (!ChargeRecalculation.CHANGES.equals(r.shipment().outcome()) || inv == null || cancelled.containsKey(inv.id())) {
                continue;
            }
            CustomerInvoice invoice = invoices.findByIdWithinCompany(inv.id(), company)
                    .orElseThrow(() -> new ResourceNotFoundException("CustomerInvoice", inv.id()));
            if (invoice.isApproved() || invoice.isCancelled()) {
                throw new BusinessRuleException("Invoice %s changed while you were looking at it. Preview again."
                        .formatted(invoice.getInvoiceNumber()));
            }
            Set<UUID> held = new LinkedHashSet<>();
            for (CustomerInvoiceLine l : invoiceLines.findByInvoice(company, invoice.getId())) {
                held.add(l.getShipmentId());
                carried.put(l.getShipmentId(), l);
            }
            cancelled.put(invoice.getId(), held);
            cancelledInvoices.put(invoice.getId(), invoice);
            billingService.cancel(invoice.getId());
        }

        // 3. Re-price.
        Map<UUID, ChargeRecalculation> done = LookupRun.during(() -> {
            Map<UUID, ChargeRecalculation> priced = new LinkedHashMap<>();
            for (Map.Entry<UUID, Row> e : planned.entrySet()) {
                ChargeRecalculation r = e.getValue().shipment();
                if (ChargeRecalculation.CHANGES.equals(r.outcome())) {
                    r = price(e.getKey(), true, why, scope);
                    letGo();
                }
                priced.put(e.getKey(), r);
            }
            return priced;
        });

        // 4. Raise each cancelled invoice again with the same shipments, at their new amounts. The generator reads
        //    the amounts and the freed lines with native SQL: write everything above first.
        if (!cancelled.isEmpty()) {
            em.flush();
        }
        Map<UUID, String> replacedBy = new HashMap<>();
        for (Map.Entry<UUID, Set<UUID>> e : cancelled.entrySet()) {
            // Read again: the one from step 2 was let go with the bookings.
            CustomerInvoice old = invoices.findByIdWithinCompany(e.getKey(), company)
                    .orElseThrow(() -> new ResourceNotFoundException("CustomerInvoice", e.getKey()));
            String newNumber = generator.generate(customerId, old.getPeriodTo(), InvoiceSource.MANUAL, e.getValue(),
                            "Replaces " + old.getInvoiceNumber() + " (charges recalculated)")
                    .map(CustomerInvoice::getInvoiceNumber).orElse(null);
            old.setRemarks(clip("Cancelled: charges recalculated." + (newNumber == null ? "" : " Replaced by " + newNumber + "."), 255));
            invoices.save(old);
            replacedBy.put(e.getKey(), newNumber);
        }

        // 5. The register.
        List<Row> rows = new ArrayList<>();
        for (Map.Entry<UUID, ChargeRecalculation> e : done.entrySet()) {
            rows.add(new Row(e.getValue(), planned.get(e.getKey()).invoice()));
        }
        Totals t = totals(rows);
        ChargeRecalculationRun run = runs.save(ChargeRecalculationRun.builder()
                .customerId(customerId).periodFrom(from).periodTo(to).reason(why)
                .shipmentsChanged((int) rows.stream().filter(r -> ChargeRecalculation.CHANGED.equals(r.shipment().outcome())).count())
                .shipmentsSkipped(t.skipped())
                .previousTotal(t.previousTotal()).newTotal(t.newTotal())
                .cancelledInvoices(joinOrNull(cancelledInvoices.values().stream().map(CustomerInvoice::getInvoiceNumber).toList()))
                .newInvoices(joinOrNull(replacedBy.values().stream().filter(Objects::nonNull).toList()))
                .build());
        List<ChargeRecalculationRunLine> lines = new ArrayList<>();
        for (Row r : rows) {
            ChargeRecalculation s = r.shipment();
            boolean moved = r.invoice() != null && cancelled.containsKey(r.invoice().id());
            lines.add(runLines.save(ChargeRecalculationRunLine.builder()
                    .runId(run.getId()).shipmentId(s.shipmentId()).shipmentNumber(s.shipmentNumber())
                    .bookingDate(s.bookingDate()).previousAmount(money(s.previousNet())).newAmount(money(s.newNet()))
                    .outcome(ChargeRecalculation.CHANGES.equals(s.outcome()) ? ChargeRecalculation.CHANGED : s.outcome())
                    .message(clip(messageOf(s), 500))
                    .invoiceNumber(r.invoice() == null ? null : r.invoice().number())
                    .newInvoiceNumber(moved ? replacedBy.get(r.invoice().id()) : null)
                    .chargeDetails(detailsJson(s.parts()))
                    .build()));
        }
        for (CustomerInvoiceLine l : carried.values()) {
            if (done.containsKey(l.getShipmentId())) {
                continue;
            }
            CustomerInvoice old = cancelledInvoices.get(l.getInvoiceId());
            lines.add(runLines.save(ChargeRecalculationRunLine.builder()
                    .runId(run.getId()).shipmentId(l.getShipmentId()).shipmentNumber(l.getShipmentNumber())
                    .bookingDate(l.getBookingDate()).previousAmount(money(l.getAmount())).newAmount(money(l.getAmount()))
                    .outcome(ChargeRecalculation.UNCHANGED)
                    .message("Not recalculated: moved with the rest of invoice %s to the new invoice, at the same amount."
                            .formatted(old.getInvoiceNumber()))
                    .invoiceNumber(old.getInvoiceNumber()).newInvoiceNumber(replacedBy.get(l.getInvoiceId()))
                    .build()));
        }
        log.info("Charges recalculated for customer {} ({} to {}) in company {}: {} changed, total {} -> {}; invoices cancelled {}, raised {}",
                customerId, from, to, company, run.getShipmentsChanged(), t.previousTotal(), t.newTotal(),
                run.getCancelledInvoices(), run.getNewInvoices());
        return new RunView(run, userName(run.getCreatedBy()), lines);
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    /** The before/after charges as JSON for the register; null when there are none. */
    static String detailsJson(List<ShipmentService.ChargePart> parts) {
        if (parts == null || parts.isEmpty()) {
            return null;
        }
        try {
            return JSON.writeValueAsString(parts);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Charge details could not be written", e);
        }
    }

    /** The register's stored charges back as a list; empty for older runs or anything unreadable. */
    public static List<ShipmentService.ChargePart> detailsOf(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return List.of(JSON.readValue(json, ShipmentService.ChargePart[].class));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            log.warn("Unreadable charge details in the recalculation register: {}", e.getOriginalMessage());
            return List.of();
        }
    }

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<RunSummary> runs(UUID customerId) {
        UUID company = requireCompany();
        return runs.findForCustomer(company, customerId).stream()
                .map(r -> new RunSummary(r, userName(r.getCreatedBy()))).toList();
    }

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public RunView run(UUID runId) {
        UUID company = requireCompany();
        ChargeRecalculationRun run = runs.findByIdWithinCompany(runId, company)
                .orElseThrow(() -> new ResourceNotFoundException("ChargeRecalculationRun", runId));
        return new RunView(run, userName(run.getCreatedBy()), runLines.findByRun(company, runId));
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Writes what is waiting and lets go of the booking just priced. Kept, every booking of the run would be compared with
     * its saved state again before each later lookup: a run of a few hundred bookings then took minutes.
     */
    private void letGo() {
        em.flush();
        em.clear();
    }

    private ChargeRecalculation price(UUID id, boolean apply, String why, Scope scope) {
        return switch (scope) {
            case EVERYTHING -> shipmentService.recalculateCreditCharges(id, apply, why);
            case ROUND_OFF -> shipmentService.recalculateForRoundOff(id, apply, why);
            case ODA -> shipmentService.recalculateForOda(id, apply, why);
        };
    }

    private ChargeRecalculation priceSafely(UUID id, Scope scope) {
        try {
            return price(id, false, null, scope);
        } catch (BusinessRuleException e) {
            return new ChargeRecalculation(id, numberOf(id), null, null, null, null, ChargeRecalculation.SKIPPED,
                    "Cannot be priced: " + e.getMessage(), List.of());
        }
    }

    /** The customer's bookings in the period (by booking date), not cancelled, oldest first. */
    private List<UUID> shipmentsOf(UUID company, UUID customerId, LocalDate from, LocalDate to) {
        if (customerId == null) {
            throw new BusinessRuleException("Choose the business customer.");
        }
        if (from == null || to == null) {
            throw new BusinessRuleException("Choose the booking period: from and to dates.");
        }
        if (to.isBefore(from)) {
            throw new BusinessRuleException("The 'to' date is before the 'from' date.");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_DAYS) {
            throw new BusinessRuleException("Recalculate at most one year of bookings at a time.");
        }
        @SuppressWarnings("unchecked")
        List<Object> rows = em.createNativeQuery("SELECT s.id FROM shipments s WHERE s.company_id = :c AND s.deleted = 0 "
                        + "AND s.business_customer_id = :cid AND s.status <> 'CANCELLED' "
                        + "AND s.booking_date BETWEEN :f AND :t ORDER BY s.booking_date, s.shipment_number")
                .setParameter("c", TimeOrderedUuid.toBytes(company))
                .setParameter("cid", TimeOrderedUuid.toBytes(customerId))
                .setParameter("f", from).setParameter("t", to)
                .setMaxResults(MAX_SHIPMENTS + 1).getResultList();
        if (rows.size() > MAX_SHIPMENTS) {
            throw new BusinessRuleException("More than %d bookings in that period: choose a shorter one.".formatted(MAX_SHIPMENTS));
        }
        return rows.stream().map(ChargeRecalculationService::uuid).toList();
    }

    /** The live invoice each shipment is on. */
    private Map<UUID, InvoiceRef> invoicesOf(UUID company, List<UUID> ids) {
        Map<UUID, InvoiceRef> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("SELECT l.shipment_id, i.id, i.invoice_number, i.approval_status "
                        + "FROM customer_invoice_lines l JOIN customer_invoices i ON i.id = l.invoice_id AND i.deleted = 0 "
                        + "WHERE l.company_id = :c AND l.deleted = 0 AND l.shipment_id IN (:ids)")
                .setParameter("c", TimeOrderedUuid.toBytes(company))
                .setParameter("ids", ids.stream().map(TimeOrderedUuid::toBytes).toList())
                .getResultList();
        for (Object[] r : rows) {
            out.put(uuid(r[0]), new InvoiceRef(uuid(r[1]), String.valueOf(r[2]),
                    ApprovalStatus.APPROVED.name().equals(String.valueOf(r[3]))));
        }
        return out;
    }

    private String numberOf(UUID shipmentId) {
        @SuppressWarnings("unchecked")
        List<Object> r = em.createNativeQuery("SELECT shipment_number FROM shipments WHERE id = :id")
                .setParameter("id", TimeOrderedUuid.toBytes(shipmentId)).getResultList();
        return r.isEmpty() ? String.valueOf(shipmentId) : String.valueOf(r.get(0));
    }

    private String userName(UUID userId) {
        if (userId == null) {
            return null;
        }
        @SuppressWarnings("unchecked")
        List<Object> r = em.createNativeQuery("SELECT COALESCE(NULLIF(TRIM(CONCAT_WS(' ', first_name, last_name)), ''), email) "
                        + "FROM users WHERE id = :id")
                .setParameter("id", TimeOrderedUuid.toBytes(userId)).getResultList();
        return r.isEmpty() || r.get(0) == null ? null : r.get(0).toString();
    }

    static Totals totals(List<Row> rows) {
        int changes = 0, skipped = 0;
        BigDecimal before = BigDecimal.ZERO, after = BigDecimal.ZERO;
        for (Row r : rows) {
            ChargeRecalculation s = r.shipment();
            if (ChargeRecalculation.SKIPPED.equals(s.outcome())) {
                skipped++;
                continue;
            }
            if (ChargeRecalculation.CHANGES.equals(s.outcome()) || ChargeRecalculation.CHANGED.equals(s.outcome())) {
                changes++;
            }
            before = before.add(money(s.previousNet()));
            after = after.add(money(s.newNet()));
        }
        return new Totals(rows.size(), changes, skipped, before, after, after.subtract(before));
    }

    private static String messageOf(ChargeRecalculation s) {
        List<String> parts = new ArrayList<>();
        if (s.message() != null) {
            parts.add(s.message());
        }
        if (s.notes() != null) {
            parts.addAll(s.notes());
        }
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    private static BigDecimal money(BigDecimal v) {
        return v == null ? BigDecimal.ZERO.setScale(2) : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String joinOrNull(List<String> values) {
        return values.isEmpty() ? null : clip(String.join(", ", values), 1000);
    }

    private static String clip(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request."));
    }

    private static UUID uuid(Object bytes) {
        ByteBuffer b = ByteBuffer.wrap((byte[]) bytes);
        return new UUID(b.getLong(), b.getLong());
    }
}
