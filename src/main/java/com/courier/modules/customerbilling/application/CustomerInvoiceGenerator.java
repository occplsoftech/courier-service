package com.courier.modules.customerbilling.application;

import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLineRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceSettings;
import com.courier.modules.customerbilling.domain.CustomerInvoiceSettingsRepository;
import com.courier.modules.customerbilling.domain.InvoiceSource;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Builds one invoice for one business customer from every non-cancelled booking that is not
 * already on a live invoice. No authorisation of its own — callers are the admin service
 * (COMPANY_ADMIN) and the billing-cycle job (no user at all) — but the company must be bound
 * in {@link CompanyContext}: every query is scoped to it explicitly, since native SQL bypasses
 * the Hibernate company filter.
 *
 * <p>Shipments are matched to the customer only by {@code business_customer_id}: the business customer chosen on the
 * booking (the credit client; every customer-portal booking carries it). A booking without one is never billed to a
 * customer, whatever its sender's mobile or name: the sender's mobile is often the shared placeholder 9999999999, and
 * matching on it put walk-in counter bookings on a business customer's invoice. A booking on payment mode PAID is listed
 * but counted as {@code prepaid} — it was settled at the counter.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerInvoiceGenerator {

    private static final int NUMBER_ATTEMPTS = 20;
    /** Billing days are India days: a booking at 00:30 IST on the 1st belongs to the 1st, not the day before (UTC). */
    static final java.time.ZoneId BILLING_ZONE = java.time.ZoneId.of("Asia/Kolkata");

    private final CustomerInvoiceRepository invoices;
    private final CustomerInvoiceLineRepository lines;
    private final AuditService auditService;
    private final CustomerInvoiceSettingsRepository settingsRepository;

    @PersistenceContext
    private EntityManager em;

    /**
     * An unbilled booking, as read from {@code shipments}. {@code amount} = the booking's net charge + its additional
     * charges / expenses ({@code expense}, billed as entered, no GST; {@code expenseNote} = their reasons). A PAID
     * booking settled its net charge at the counter: only that part is {@link #prepaidAmount()}.
     */
    public record Unbilled(UUID shipmentId, String shipmentNumber, LocalDate bookingDate, String consignee,
                           String destinationPincode, int quantity, BigDecimal weight, String paymentMode,
                           boolean prepaid, BigDecimal gst, BigDecimal amount, BigDecimal expense, String expenseNote,
                           String destinationCity, String mode, Breakup breakup) {
        public Unbilled(UUID shipmentId, String shipmentNumber, LocalDate bookingDate, String consignee,
                        String destinationPincode, int quantity, BigDecimal weight, String paymentMode,
                        boolean prepaid, BigDecimal gst, BigDecimal amount, BigDecimal expense, String expenseNote,
                        String destinationCity, String mode) {
            this(shipmentId, shipmentNumber, bookingDate, consignee, destinationPincode, quantity, weight, paymentMode,
                    prepaid, gst, amount, expense, expenseNote, destinationCity, mode, null);
        }

        public Unbilled(UUID shipmentId, String shipmentNumber, LocalDate bookingDate, String consignee,
                        String destinationPincode, int quantity, BigDecimal weight, String paymentMode,
                        boolean prepaid, BigDecimal gst, BigDecimal amount, BigDecimal expense, String expenseNote) {
            this(shipmentId, shipmentNumber, bookingDate, consignee, destinationPincode, quantity, weight, paymentMode,
                    prepaid, gst, amount, expense, expenseNote, null, null);
        }

        public Unbilled(UUID shipmentId, String shipmentNumber, LocalDate bookingDate, String consignee,
                        String destinationPincode, int quantity, BigDecimal weight, String paymentMode,
                        boolean prepaid, BigDecimal gst, BigDecimal amount) {
            this(shipmentId, shipmentNumber, bookingDate, consignee, destinationPincode, quantity, weight, paymentMode,
                    prepaid, gst, amount, BigDecimal.ZERO.setScale(2), null);
        }

        /** The part already paid at the counter (a PAID booking's net charge, not its later expenses). */
        public BigDecimal prepaidAmount() {
            return prepaid ? amount.subtract(expense) : BigDecimal.ZERO;
        }

        /** The freight charge before GST: the booking's net amount less its GST (expenses excluded). */
        public BigDecimal taxable() {
            return amount.subtract(expense).subtract(gst).max(BigDecimal.ZERO);
        }
    }

    /**
     * The booking's charges as stored on {@code shipment_charges}: freight, the rate card's docket / mathadi / packing
     * (null before V280 or without a rate card), fuel surcharge, FOV (insurance) and ODA. Fuel and FOV include a customer
     * zone card's own fuel and FOV (V285), which the booking carries inside its Other Charges.
     */
    public record Breakup(BigDecimal freight, BigDecimal docket, BigDecimal mathadi, BigDecimal packing,
                          BigDecimal fuel, BigDecimal fov, BigDecimal oda) {
    }

    /** What decides the invoice's GST: the rate, and the company's and the customer's (place of supply) states. */
    public record TaxContext(BigDecimal gstPercent, String companyStateCode, String supplyStateCode, String supplyState) {
        /** CGST + SGST when both are in the same state; an unknown customer state is taken as the company's. */
        public boolean intraState() {
            return supplyStateCode == null || companyStateCode == null || supplyStateCode.equals(companyStateCode);
        }
    }

    public record CustomerBillingInfo(UUID id, String mobile, String type, String status, BillingFrequency frequency) {
    }

    @Transactional(readOnly = true)
    public CustomerBillingInfo customerInfo(UUID customerId) {
        UUID company = requireCompany();
        @SuppressWarnings("unchecked")
        List<Object[]> r = em.createNativeQuery("SELECT mobile, customer_type, status, billing_frequency FROM customers "
                        + "WHERE id = :id AND company_id = :c AND deleted = 0")
                .setParameter("id", TimeOrderedUuid.toBytes(customerId))
                .setParameter("c", TimeOrderedUuid.toBytes(company)).getResultList();
        if (r.isEmpty()) {
            throw new BusinessRuleException("No such customer: " + customerId);
        }
        Object[] row = r.get(0);
        return new CustomerBillingInfo(customerId, String.valueOf(row[0]), String.valueOf(row[1]),
                String.valueOf(row[2]), BillingFrequency.valueOf(String.valueOf(row[3])));
    }

    /** Every booking of the customer, booked on or before {@code upTo}, not cancelled and not on a live invoice. */
    @Transactional(readOnly = true)
    public List<Unbilled> unbilled(UUID customerId, LocalDate upTo) {
        return unbilled(customerId, null, upTo);
    }

    /**
     * Every booking of the customer booked from {@code from} (inclusive; null = no start) to {@code upTo} (inclusive),
     * not cancelled, not on a live invoice and priced (a "rate pending" booking waits until it has its price, V302).
     * Days are India days (00:00–24:00 IST).
     */
    @Transactional(readOnly = true)
    public List<Unbilled> unbilled(UUID customerId, LocalDate from, LocalDate upTo) {
        UUID company = requireCompany();
        if (from != null && from.isAfter(upTo)) {
            throw new BusinessRuleException("The start date is after the end date.");
        }
        customerInfo(customerId); // the customer must exist in this company
        var query = em.createNativeQuery(SELECT
                        + "WHERE s.company_id = :c AND s.deleted = 0 AND s.status <> 'CANCELLED' AND s.legacy_order_id IS NULL AND s.rate_pending = FALSE "
                        + "AND s.business_customer_id = :cid AND s.created_at < :before "
                        + (from == null ? "" : "AND s.created_at >= :after ")
                        + "AND NOT EXISTS (SELECT 1 FROM customer_invoice_lines l WHERE l.shipment_id = s.id AND l.deleted = 0) "
                        + "ORDER BY s.created_at, s.shipment_number")
                .setParameter("c", TimeOrderedUuid.toBytes(company))
                .setParameter("cid", TimeOrderedUuid.toBytes(customerId))
                .setParameter("before", Timestamp.from(upTo.plusDays(1).atStartOfDay(BILLING_ZONE).toInstant()));
        if (from != null) {
            query.setParameter("after", Timestamp.from(from.atStartOfDay(BILLING_ZONE).toInstant()));
        }
        return read(query.getResultList());
    }

    /** One row of the unbilled shipments report. {@code ratePending}: it cannot be billed until it has a price. */
    public record UnbilledShipment(UUID customerId, String customerCode, String customerName, boolean ratePending, Unbilled booking) {
    }

    /**
     * Every business customer's bookings not on a live invoice, booked from {@code from} (null = no start) to {@code upTo}:
     * what {@link #unbilled(UUID, LocalDate, LocalDate)} would bill, plus the ones still waiting for a rate, marked.
     */
    @Transactional(readOnly = true)
    public List<UnbilledShipment> unbilledShipments(LocalDate from, LocalDate upTo) {
        if (from != null && from.isAfter(upTo)) {
            throw new BusinessRuleException("The start date is after the end date.");
        }
        var query = em.createNativeQuery(COLUMNS + ", s.business_customer_id, cu.customer_code, "
                        + "COALESCE(NULLIF(TRIM(cu.company_name), ''), TRIM(CONCAT_WS(' ', cu.first_name, cu.last_name))), s.rate_pending "
                        + FROM + "JOIN customers cu ON cu.id = s.business_customer_id AND cu.company_id = s.company_id AND cu.deleted = 0 "
                        + "WHERE s.company_id = :c AND s.deleted = 0 AND s.status <> 'CANCELLED' AND s.legacy_order_id IS NULL "
                        + "AND s.created_at < :before " + (from == null ? "" : "AND s.created_at >= :after ")
                        + "AND NOT EXISTS (SELECT 1 FROM customer_invoice_lines l WHERE l.shipment_id = s.id AND l.deleted = 0) "
                        + "ORDER BY s.created_at, s.shipment_number")
                .setParameter("c", TimeOrderedUuid.toBytes(requireCompany()))
                .setParameter("before", Timestamp.from(upTo.plusDays(1).atStartOfDay(BILLING_ZONE).toInstant()));
        if (from != null) {
            query.setParameter("after", Timestamp.from(from.atStartOfDay(BILLING_ZONE).toInstant()));
        }
        List<?> rows = query.getResultList();
        List<Unbilled> bookings = read(rows);
        List<UnbilledShipment> out = new ArrayList<>(bookings.size());
        for (int i = 0; i < bookings.size(); i++) {
            Object[] r = (Object[]) rows.get(i);
            boolean pending = r[25] instanceof Boolean b ? b : r[25] != null && ((Number) r[25]).intValue() != 0;
            out.add(new UnbilledShipment(uuid(r[22]), r[23] == null ? null : r[23].toString(),
                    r[24] == null ? null : r[24].toString(), pending, bookings.get(i)));
        }
        return out;
    }

    /** How many of the customer's bookings in that period (null {@code from} = no start) still wait for a rate. */
    @Transactional(readOnly = true)
    public int ratePending(UUID customerId, LocalDate from, LocalDate upTo) {
        var query = em.createNativeQuery("SELECT COUNT(*) FROM shipments s WHERE s.company_id = :c AND s.deleted = 0 "
                        + "AND s.status <> 'CANCELLED' AND s.rate_pending = TRUE AND s.business_customer_id = :cid "
                        + "AND s.created_at < :before " + (from == null ? "" : "AND s.created_at >= :after"))
                .setParameter("c", TimeOrderedUuid.toBytes(requireCompany()))
                .setParameter("cid", TimeOrderedUuid.toBytes(customerId))
                .setParameter("before", Timestamp.from(upTo.plusDays(1).atStartOfDay(BILLING_ZONE).toInstant()));
        if (from != null) {
            query.setParameter("after", Timestamp.from(from.atStartOfDay(BILLING_ZONE).toInstant()));
        }
        return ((Number) query.getSingleResult()).intValue();
    }

    /** The current figures of these shipments (not cancelled), whatever invoice they are on: a proforma's refresh. */
    @Transactional(readOnly = true)
    public List<Unbilled> current(java.util.Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) {
            return List.of();
        }
        UUID company = requireCompany();
        var query = em.createNativeQuery(SELECT
                        + "WHERE s.company_id = :c AND s.deleted = 0 AND s.status <> 'CANCELLED' AND s.id IN (:ids) "
                        + "ORDER BY s.created_at, s.shipment_number")
                .setParameter("c", TimeOrderedUuid.toBytes(company))
                .setParameter("ids", shipmentIds.stream().map(TimeOrderedUuid::toBytes).toList());
        return read(query.getResultList());
    }

    /** A booking's invoice columns. TO = the destination city (else the delivery pincode's district); MODE = service type, prefixed LAPTOP- for laptop bookings. */
    private static final String COLUMNS =
            "SELECT s.id, s.shipment_number, s.created_at, s.receiver_name, s.delivery_pincode, "
                    + "s.number_of_packages, s.actual_weight, pm.name, pm.code, sc.gst_amount, sc.net_amount, "
                    + "(SELECT COALESCE(SUM(e.amount), 0) FROM shipment_expenses e WHERE e.shipment_id = s.id AND e.deleted = 0), "
                    + "(SELECT GROUP_CONCAT(CONCAT(e.reason, ' ₹', e.amount) ORDER BY e.created_at SEPARATOR '; ') "
                    + "   FROM shipment_expenses e WHERE e.shipment_id = s.id AND e.deleted = 0), "
                    + "COALESCE(NULLIF(TRIM(s.to_city), ''), (SELECT d.name FROM master_pincodes p JOIN master_areas a ON a.id = p.area_id "
                    + "   JOIN master_cities ci ON ci.id = a.city_id JOIN master_districts d ON d.id = ci.district_id "
                    + "   WHERE p.code = s.delivery_pincode AND p.deleted = 0 ORDER BY p.created_at LIMIT 1)), "
                    + "CONCAT_WS('-', CASE WHEN UPPER(pt.code) = 'LAPTOP' THEN 'LAPTOP' END, UPPER(COALESCE(st.name, st.code))), "
                    + "sc.freight, sc.docket_charge, sc.mathadi_charge, sc.packing_charge, sc.fuel_charge + COALESCE(sc.card_fuel_charge, 0), sc.insurance_charge + COALESCE(sc.card_fov_charge, 0), sc.oda_charge ";

    private static final String FROM =
            "FROM shipments s LEFT JOIN shipment_charges sc ON sc.shipment_id = s.id AND sc.deleted = 0 "
                    + "LEFT JOIN master_payment_modes pm ON pm.id = s.payment_mode_id "
                    + "LEFT JOIN master_service_types st ON st.id = s.service_type_id "
                    + "LEFT JOIN master_package_types pt ON pt.id = s.package_type_id ";

    private static final String SELECT = COLUMNS + FROM;

    private static List<Unbilled> read(List<?> result) {
        List<Unbilled> out = new ArrayList<>();
        for (Object o : result) {
            Object[] r = (Object[]) o;
            BigDecimal expense = dec(r[11], 2);
            String note = r[12] == null ? null : r[12].toString();
            if (note != null && note.length() > 500) note = note.substring(0, 497) + "...";
            String city = r[13] == null ? null : cut(r[13].toString().trim().toUpperCase(java.util.Locale.ROOT), 100);
            String mode = r[14] == null || r[14].toString().isBlank() ? null : cut(r[14].toString(), 60);
            out.add(new Unbilled(uuid(r[0]), String.valueOf(r[1]), ((Timestamp) r[2]).toInstant().atZone(BILLING_ZONE).toLocalDate(),
                    r[3] == null ? null : r[3].toString(), r[4] == null ? null : r[4].toString(),
                    r[5] == null ? 0 : ((Number) r[5]).intValue(), dec(r[6], 3), r[7] == null ? null : r[7].toString(),
                    "PAID".equals(r[8]), dec(r[9], 2), dec(r[10], 2).add(expense), expense, note, city, mode,
                    r.length > 15 && r[15] != null ? new Breakup(dec(r[15], 2), decOrNull(r[16]), decOrNull(r[17]),
                            decOrNull(r[18]), dec(r[19], 2), dec(r[20], 2), dec(r[21], 2)) : null));
        }
        return out;
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    /**
     * Invoices everything unbilled up to {@code periodTo}. Empty when there is nothing to bill.
     */
    @Transactional
    public Optional<CustomerInvoice> generate(UUID customerId, LocalDate periodTo, InvoiceSource source) {
        return generate(customerId, null, periodTo, source, null, null);
    }

    /** Invoices everything unbilled booked from {@code periodFrom} (null = no start) to {@code periodTo}. */
    @Transactional
    public Optional<CustomerInvoice> generate(UUID customerId, LocalDate periodFrom, LocalDate periodTo, InvoiceSource source) {
        return generate(customerId, periodFrom, periodTo, source, null, null);
    }

    /**
     * Invoices only {@code shipmentIds} among the unbilled up to {@code periodTo} (null = all of them): the invoice that
     * replaces one cancelled for a charge recalculation holds exactly the same shipments. {@code remarks} goes on it.
     */
    @Transactional
    public Optional<CustomerInvoice> generate(UUID customerId, LocalDate periodTo, InvoiceSource source,
                                              java.util.Set<UUID> shipmentIds, String remarks) {
        return generate(customerId, null, periodTo, source, shipmentIds, remarks);
    }

    /** The full form: booked from {@code periodFrom} (null = no start) to {@code periodTo}, optionally only {@code shipmentIds}. */
    @Transactional
    public Optional<CustomerInvoice> generate(UUID customerId, LocalDate periodFrom, LocalDate periodTo, InvoiceSource source,
                                              java.util.Set<UUID> shipmentIds, String remarks) {
        UUID company = requireCompany();
        CustomerBillingInfo customer = customerInfo(customerId);
        List<Unbilled> items = unbilled(customerId, periodFrom, periodTo);
        if (shipmentIds != null) {
            items = items.stream().filter(u -> shipmentIds.contains(u.shipmentId())).toList();
        }
        if (items.isEmpty()) {
            return Optional.empty();
        }
        LocalDate today = LocalDate.now(BILLING_ZONE);
        CustomerInvoiceSettings settings = settingsRepository.findForCompany(company).orElse(null);
        String proforma = nextProformaNumber(company, today);
        CustomerInvoice invoice = CustomerInvoice.builder()
                .customerId(customerId).invoiceNumber(proforma).proformaNumber(proforma).invoiceDate(today)
                .periodFrom(periodFrom != null ? periodFrom : items.get(0).bookingDate()).periodTo(periodTo)
                .billingFrequency(customer.frequency()).source(source)
                .creditDays(settings == null ? 0 : settings.getDefaultCreditDays())
                .remarks(remarks).build();
        List<CustomerInvoiceLine> built = new ArrayList<>();
        for (Unbilled u : items) {
            built.add(fill(CustomerInvoiceLine.builder().shipmentId(u.shipmentId()).build(), u));
        }
        applyTotals(invoice, built, taxContext(company, customerId));
        CustomerInvoice saved = invoices.save(invoice);
        for (CustomerInvoiceLine line : built) {
            line.setInvoiceId(saved.getId());
            lines.save(line);
        }
        BigDecimal total = saved.getTotalAmount();
        log.info("Customer invoice {} ({}) generated for customer {} in company {}: {} shipment(s), total {}",
                saved.getInvoiceNumber(), source, customerId, company, items.size(), total);
        auditService.record(AuditAction.CUSTOMER_INVOICE_GENERATED, "CustomerInvoice", saved.getId(),
                Map.of("invoiceNumber", saved.getInvoiceNumber(), "customerId", customerId.toString(),
                        "source", source.name(), "shipments", items.size(), "total", total.toPlainString()));
        return Optional.of(saved);
    }

    /** The next proforma number in the date's financial year: PF/2026-27/0001, never reused (cancelled ones count). */
    private String nextProformaNumber(UUID company, LocalDate date) {
        byte[] c = TimeOrderedUuid.toBytes(company);
        String fy = InvoiceTax.financialYear(date);
        long seq = invoices.countProformas(c, "PF/" + fy + "/%");
        for (int i = 0; i < NUMBER_ATTEMPTS; i++) {
            String candidate = InvoiceTax.proformaNumber(fy, ++seq);
            if (invoices.countNumber(c, candidate) == 0) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not allocate a proforma number");
    }

    /** Copies a booking's current figures onto an invoice line. */
    static CustomerInvoiceLine fill(CustomerInvoiceLine line, Unbilled u) {
        line.setShipmentNumber(u.shipmentNumber());
        line.setBookingDate(u.bookingDate());
        line.setConsignee(u.consignee() == null ? null : cut(u.consignee(), 150));
        line.setDestinationPincode(u.destinationPincode());
        line.setDestinationCity(u.destinationCity());
        line.setMode(u.mode());
        line.setQuantity(u.quantity());
        line.setActualWeight(u.weight());
        line.setPaymentMode(u.paymentMode());
        line.setPrepaid(u.prepaid());
        line.setGstAmount(u.gst());
        line.setExpenseAmount(u.expense());
        line.setExpenseNote(u.expenseNote());
        line.setTaxableAmount(u.taxable());
        line.setAmount(u.amount());
        breakup(line, u);
        return line;
    }

    /**
     * The line's charge columns. They always add up to the taxable value: Other is what the named charges leave over
     * (COD, To-Pay, door delivery, Charges Master lines, typed other charges, discount and round-off — and an older
     * booking's docket / mathadi / packing, kept only in its handling or other charges).
     */
    private static void breakup(CustomerInvoiceLine line, Unbilled u) {
        Breakup b = u.breakup();
        if (b == null) {
            line.setFreightCharge(null); line.setDocketCharge(null); line.setMathadiCharge(null); line.setPackingCharge(null);
            line.setFuelCharge(null); line.setFovCharge(null); line.setOdaCharge(null); line.setOtherCharge(null);
            return;
        }
        line.setFreightCharge(b.freight());
        line.setDocketCharge(b.docket());
        line.setMathadiCharge(b.mathadi());
        line.setPackingCharge(b.packing());
        line.setFuelCharge(b.fuel());
        line.setFovCharge(b.fov());
        line.setOdaCharge(b.oda());
        BigDecimal named = b.freight().add(nz(b.docket())).add(nz(b.mathadi())).add(nz(b.packing()))
                .add(b.fuel()).add(b.fov()).add(b.oda());
        line.setOtherCharge(u.taxable().subtract(named).setScale(2, RoundingMode.HALF_UP));
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal decOrNull(Object o) {
        return o == null ? null : dec(o, 2);
    }

    /**
     * Totals from the lines: counts, weight, what was prepaid, and GST on the taxable total ({@link InvoiceTax}) —
     * CGST + SGST or IGST by the place of supply. {@code totalAmount} is the rounded grand total.
     */
    static void applyTotals(CustomerInvoice invoice, List<CustomerInvoiceLine> lines, TaxContext tax) {
        BigDecimal taxable = BigDecimal.ZERO, expenses = BigDecimal.ZERO, prepaid = BigDecimal.ZERO, weight = BigDecimal.ZERO;
        int qty = 0;
        for (CustomerInvoiceLine l : lines) {
            BigDecimal expense = l.getExpenseAmount() == null ? BigDecimal.ZERO : l.getExpenseAmount();
            taxable = taxable.add(l.getTaxableAmount() != null ? l.getTaxableAmount()
                    : l.getAmount().subtract(expense).subtract(l.getGstAmount()).max(BigDecimal.ZERO));
            expenses = expenses.add(expense);
            weight = weight.add(l.getActualWeight());
            qty += l.getQuantity();
            if (l.isPrepaid()) {
                prepaid = prepaid.add(l.getAmount().subtract(expense));
            }
        }
        InvoiceTax.Totals t = InvoiceTax.compute(taxable, expenses, tax.gstPercent(), tax.intraState());
        invoice.setShipmentsCount(lines.size());
        invoice.setTotalQuantity(qty);
        invoice.setTotalWeight(weight);
        invoice.setTaxableAmount(t.taxable());
        invoice.setExpenseAmount(t.expenses());
        invoice.setGstPercent(t.gstPercent());
        invoice.setCgstAmount(t.cgst());
        invoice.setSgstAmount(t.sgst());
        invoice.setIgstAmount(t.igst());
        invoice.setGstAmount(t.gst());
        invoice.setRoundOff(t.roundOff());
        invoice.setTotalAmount(t.grandTotal());
        invoice.setPrepaidAmount(prepaid.min(t.grandTotal()));
        invoice.setSupplyStateCode(tax.supplyStateCode());
        invoice.setSupplyState(tax.supplyState());
        invoice.refreshStatus();
    }

    /**
     * Brings a proforma up to date with its bookings as they are now (edited weight, charges, consignee…): each line is
     * re-read, a booking cancelled since is taken off, and the totals and GST are worked out again. Final invoices never change.
     */
    @Transactional
    public CustomerInvoice refresh(CustomerInvoice invoice) {
        invoice.requireProforma();
        UUID company = requireCompany();
        List<CustomerInvoiceLine> current = lines.findByInvoice(company, invoice.getId());
        Map<UUID, Unbilled> now = new java.util.HashMap<>();
        for (Unbilled u : current(current.stream().map(CustomerInvoiceLine::getShipmentId).toList())) {
            now.put(u.shipmentId(), u);
        }
        UUID actor = com.courier.shared.security.SecurityUtils.getCurrentUserId().orElse(null);
        List<CustomerInvoiceLine> kept = new ArrayList<>();
        for (CustomerInvoiceLine line : current) {
            Unbilled u = now.get(line.getShipmentId());
            if (u == null) {
                line.softDelete(actor);
            } else {
                fill(line, u);
                kept.add(line);
            }
            lines.save(line);
        }
        if (kept.isEmpty()) {
            throw new BusinessRuleException("Every booking on this proforma has been cancelled. Cancel the proforma instead.");
        }
        applyTotals(invoice, kept, taxContext(company, invoice.getCustomerId()));
        return invoices.save(invoice);
    }

    /**
     * Takes one shipment off a proforma (owner, IS001: a booking billed by mistake): the line is soft-deleted, so the
     * shipment is unbilled again and goes on a later invoice, and the totals and GST are worked out on what is left.
     * A refresh only re-reads the proforma's own live lines, so the removed shipment does not come back on it.
     * Returns the removed line. The last line cannot go: cancel the proforma instead.
     */
    @Transactional
    public CustomerInvoiceLine removeLine(CustomerInvoice invoice, UUID lineId) {
        invoice.requireProforma();
        UUID company = requireCompany();
        List<CustomerInvoiceLine> current = lines.findByInvoice(company, invoice.getId());
        CustomerInvoiceLine removed = current.stream().filter(l -> l.getId().equals(lineId)).findFirst()
                .orElseThrow(() -> new com.courier.shared.exception.ResourceNotFoundException("CustomerInvoiceLine", lineId));
        List<CustomerInvoiceLine> kept = current.stream().filter(l -> l != removed).toList();
        if (kept.isEmpty()) {
            throw new BusinessRuleException("This is the only booking on the proforma. Cancel the proforma instead.");
        }
        removed.softDelete(com.courier.shared.security.SecurityUtils.getCurrentUserId().orElse(null));
        lines.save(removed);
        applyTotals(invoice, kept, taxContext(company, invoice.getCustomerId()));
        invoices.save(invoice);
        return removed;
    }

    /**
     * The GST rate (the customer's own GST %, else Company Settings → Finance → Credit customer GST %, default 18%: an
     * invoice is always for a credit customer), the company's state code and the customer's (place of supply).
     */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public TaxContext taxContext(UUID company, UUID customerId) {
        byte[] c = TimeOrderedUuid.toBytes(company);
        BigDecimal pct = new BigDecimal("18.00");
        List<Object> rate = em.createNativeQuery("SELECT customer_gst_percentage FROM company_settings_config WHERE company_id = :c")
                .setParameter("c", c).getResultList();
        if (!rate.isEmpty() && rate.get(0) != null) {
            pct = new BigDecimal(rate.get(0).toString());
        }
        // The GSTIN the invoice prints (Invoice settings, else the company profile's) decides CGST + SGST or IGST.
        List<Object[]> co = em.createNativeQuery("SELECT COALESCE(NULLIF(TRIM(s.gst_number), ''), c.gst_number), c.state FROM companies c "
                        + "LEFT JOIN customer_invoice_settings s ON s.company_id = c.company_id AND s.deleted = false WHERE c.company_id = :c")
                .setParameter("c", c).getResultList();
        String companyCode = co.isEmpty() ? null : InvoiceTax.stateCode(str(co.get(0)[0]), str(co.get(0)[1]));
        List<Object[]> cu = em.createNativeQuery("SELECT gst_number, billing_state, gst_percentage FROM customers WHERE id = :id AND company_id = :c")
                .setParameter("id", TimeOrderedUuid.toBytes(customerId)).setParameter("c", c).getResultList();
        if (!cu.isEmpty() && cu.get(0)[2] != null) {
            pct = new BigDecimal(cu.get(0)[2].toString());
        }
        String supplyCode = cu.isEmpty() ? null : InvoiceTax.stateCode(str(cu.get(0)[0]), str(cu.get(0)[1]));
        if (supplyCode == null) {
            supplyCode = companyCode;
        }
        String supplyState = InvoiceTax.stateName(supplyCode);
        if (supplyState == null && !cu.isEmpty() && cu.get(0)[1] != null) {
            supplyState = cu.get(0)[1].toString().trim().toUpperCase(java.util.Locale.ROOT);
        }
        return new TaxContext(pct, companyCode, supplyCode, supplyState);
    }

    private static String str(Object o) {
        return o == null || o.toString().isBlank() ? null : o.toString().trim();
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Invoices belong to a company."));
    }

    private static UUID uuid(Object bytes) {
        ByteBuffer b = ByteBuffer.wrap((byte[]) bytes);
        return new UUID(b.getLong(), b.getLong());
    }

    private static BigDecimal dec(Object o, int scale) {
        return o == null ? BigDecimal.ZERO.setScale(scale) : new BigDecimal(o.toString()).setScale(scale, RoundingMode.HALF_UP);
    }
}
