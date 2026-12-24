package com.courier.modules.cashbill.application;

import com.courier.modules.pricing.application.PricingProperties;
import com.courier.modules.pricing.domain.RoundingRule;
import com.courier.modules.cashbill.domain.CashBill;
import com.courier.modules.cashbill.domain.CashBillRepository;
import com.courier.modules.cashbill.domain.CashBillShipment;
import com.courier.modules.cashbill.domain.CashBillShipmentRepository;
import com.courier.modules.customerbilling.application.CustomerBillingService;
import com.courier.modules.customerbilling.application.InvoiceTax;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentExpense;
import com.courier.modules.shipment.domain.ShipmentExpenseRepository;
import com.courier.modules.shipment.domain.ShipmentPayment;
import com.courier.modules.shipment.domain.ShipmentPaymentRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The GST bill of a cash booking: payment mode Paid, no business customer (those are billed by
 * {@code customerbilling}), domestic. A bill covers one shipment, or several of one customer (V294); a shipment
 * is on one live bill at most. Bills have their own number series {@code CB/<FY>/<nnnn>}.
 * The bill keeps the figures it was issued with; when the booking changes afterwards the view says so, and the company
 * admin cancels the bill so a new one can be issued.
 *
 * <p>GST (owner, 2026-12-24): booking staff say whether the bill needs GST. One charged at booking always stays on the bill;
 * on a booking charged none it is added on top at the company's rate, or the one typed, on the bill only. CGST + SGST when the
 * destination is in the company's state, else IGST; the destination is the place of supply, so a bill with GST covers one
 * destination state. On a bill for several shipments GST is added, and the total rounded, once for all of them.
 */
@Service
@RequiredArgsConstructor
public class CashBillService {

    static final String WRITERS = "hasAnyRole('COMPANY_ADMIN', 'BRANCH_MANAGER', 'BOOKING_OPERATOR')";
    private static final String ADMIN = "hasRole('COMPANY_ADMIN')";
    private static final ZoneId BILLING_ZONE = ZoneId.of("Asia/Kolkata");
    /** The two ways GST is shown: halves within the company's state, or one amount to another state. */
    public enum GstType { CGST_SGST, IGST }

    /** Shipments on one bill. */
    static final int MAX_SHIPMENTS = 50;
    private static final BigDecimal MAX_GST_PERCENT = new BigDecimal("40");
    private static final Pattern GSTIN = Pattern.compile("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]");

    private final CashBillRepository bills;
    private final CashBillShipmentRepository billShipments;
    private final ShipmentService shipments;
    private final ShipmentRepository shipmentRepository;
    private final ShipmentChargeRepository charges;
    private final ShipmentExpenseRepository expenses;
    private final ShipmentPaymentRepository payments;
    private final PaymentModeRepository paymentModes;
    private final CustomerBillingService customerBilling;
    private final PricingProperties pricingProperties;
    private final AuditService auditService;
    private final ObjectMapper json;

    @PersistenceContext
    private EntityManager em;

    public record BillLine(String label, BigDecimal amount) {
    }

    /** {@code changed}: why the live bill no longer matches its bookings; null when it does. */
    public record View(CashBill bill, List<CashBillShipment> shipments, List<BillLine> lines, CustomerBillingService.Issuer issuer,
                       String changed) {
    }

    /**
     * {@code current} is null until a bill is issued. {@code notAllowed}: why no bill can be issued; null when one can.
     * {@code taxable} … {@code total}: what a bill issued now with the asked GST would show. {@code gstCharged}: GST was
     * charged at booking, so it cannot be left out. {@code gstPercent}: the rate on the bill, or the one that would be added.
     * {@code bookedTotal}: what the customer was charged.
     */
    public record State(View current, String notAllowed, String customerName, String customerAddress, String customerMobile,
                        BigDecimal taxable, BigDecimal gst, BigDecimal total, boolean gstCharged, GstType gstType,
                        BigDecimal gstPercent, String destinationState, BigDecimal nonTaxable, BigDecimal cgst, BigDecimal sgst,
                        BigDecimal igst, BigDecimal roundOff, BigDecimal bookedTotal) {
    }

    /** {@code gst}: whether the bill needs GST, null = as charged at booking. {@code gstPercent}: the rate of GST that is added, null = the company's. */
    public record IssueCommand(String customerName, String customerAddress, String customerGstin, Boolean gst, BigDecimal gstPercent) {
    }

    /**
     * A chosen shipment as one bill for several would list it. {@code amount}: what was charged at booking.
     * {@code problem}: why it cannot be on the bill; null when it can.
     */
    public record PreviewShipment(UUID shipmentId, String shipmentNumber, String customerName, String destinationState,
                                  BigDecimal amount, String problem) {
    }

    /** {@code differentCustomers}: the bookings name more than one sender. */
    public record Preview(List<PreviewShipment> shipments, boolean differentCustomers, State state) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(WRITERS)
    public State state(UUID shipmentId, Boolean gst, BigDecimal gstPercent) {
        UUID company = requireCompany();
        Shipment s = shipments.getById(shipmentId);
        CustomerBillingService.Issuer issuer = customerBilling.issuer();
        View live = bills.findLive(company, shipmentId).map(b -> view(company, b, issuer, true)).orElse(null);
        return state(live, List.of(item(company, s, issuer)), gst, gstPercent, issuer, company);
    }

    private State state(View live, List<Item> items, Boolean gst, BigDecimal gstPercent, CustomerBillingService.Issuer issuer,
                        UUID company) {
        Result r = result(items, gst, gstPercent, rate(gstPercent, company), issuer);
        Shipment first = items.get(0).shipment();
        CashBillTax.Figures f = r.figures();
        return new State(live, r.refusal(), first.getSenderName(), first.getSenderAddress(), first.getSenderContact(),
                f == null ? null : f.taxable(), f == null ? null : f.gst(), f == null ? null : f.total(),
                r.charged(), r.supply().type(), r.percent(), r.supply().state(),
                f == null ? null : f.nonTaxable(), f == null ? null : f.cgst(), f == null ? null : f.sgst(),
                f == null ? null : f.igst(), f == null ? null : f.roundOff(), r.bookedTotal());
    }

    /** Issues the shipment's bill dated today; the live bill unchanged when it is on one already. */
    @Transactional
    @PreAuthorize(WRITERS)
    public View issue(UUID shipmentId, IssueCommand command) {
        UUID company = requireCompany();
        Shipment s = shipments.getById(shipmentId);
        CustomerBillingService.Issuer issuer = customerBilling.issuer();
        CashBill live = bills.findLive(company, shipmentId).orElse(null);
        if (live != null) {
            return view(company, live, issuer, false);
        }
        return issue(company, List.of(item(company, s, issuer)), issuer, command);
    }

    /** What {@link #issueCombined} would bill, or why it cannot. Reads only. */
    @Transactional(readOnly = true)
    @PreAuthorize(WRITERS)
    public Preview preview(List<UUID> shipmentIds, Boolean gst, BigDecimal gstPercent) {
        UUID company = requireCompany();
        CustomerBillingService.Issuer issuer = customerBilling.issuer();
        List<Item> items = items(company, shipmentIds, issuer);
        return new Preview(items.stream().map(i -> new PreviewShipment(i.shipment().getId(), i.shipment().getShipmentNumber(),
                        i.shipment().getSenderName(), i.supply().state(), i.booked() == null ? null : i.booked().total(),
                        i.problem())).toList(),
                items.stream().map(i -> normal(i.shipment().getSenderName())).distinct().count() > 1,
                state(null, items, gst, gstPercent, issuer, company));
    }

    /** One bill, dated today, for all the shipments. Refused as a whole when any of them cannot be on it. */
    @Transactional
    @PreAuthorize(WRITERS)
    public View issueCombined(List<UUID> shipmentIds, IssueCommand command) {
        UUID company = requireCompany();
        CustomerBillingService.Issuer issuer = customerBilling.issuer();
        return issue(company, items(company, shipmentIds, issuer), issuer, command);
    }

    private View issue(UUID company, List<Item> items, CustomerBillingService.Issuer issuer, IssueCommand command) {
        String gstin = gstin(command.customerGstin());
        Result r = result(items, command.gst(), command.gstPercent(), rate(command.gstPercent(), company), issuer);
        if (r.refusal() != null) {
            throw new BusinessRuleException(r.refusal());
        }
        Shipment s = items.get(0).shipment();
        CashBillTax.Figures f = r.figures();
        String name = text(command.customerName(), s.getSenderName(), 150, "customer name");
        if (name == null) {
            throw new BusinessRuleException("Enter the customer's name for the bill.");
        }
        LocalDate today = LocalDate.now(BILLING_ZONE);
        String fy = InvoiceTax.financialYear(today);
        byte[] c = TimeOrderedUuid.toBytes(company);
        bills.advanceSeries(c, fy);
        int no = bills.lastNo(c, fy);
        CashBill saved = bills.saveAndFlush(CashBill.builder()
                .shipmentId(s.getId()).shipmentNumber(s.getShipmentNumber())
                .billNumber(number(fy, no)).seriesFy(fy).seriesNo(no).billDate(today).status(CashBill.Status.ISSUED)
                .customerName(name).customerAddress(text(command.customerAddress(), s.getSenderAddress(), 500, "address"))
                .customerMobile(s.getSenderContact()).customerGstin(gstin)
                .supplyStateCode(r.supply().code()).supplyState(r.supply().state())
                .chargeLines(write(f.lines())).taxableAmount(f.taxable()).nonTaxableAmount(f.nonTaxable())
                .gstPercent(f.gstPercent()).cgstAmount(f.cgst()).sgstAmount(f.sgst()).igstAmount(f.igst())
                .roundOff(f.roundOff()).totalAmount(f.total()).build());
        List<CashBillShipment> lines = new ArrayList<>();
        for (Item i : items) {
            Shipment one = i.shipment();
            lines.add(CashBillShipment.builder().billId(saved.getId()).lineNo(lines.size() + 1).shipmentId(one.getId()).live(true)
                    .shipmentNumber(one.getShipmentNumber()).bookingDate(one.getBookingDate()).fromCity(one.getFromCity())
                    .toCity(one.getToCity()).receiverName(one.getReceiverName()).numberOfPackages(one.getNumberOfPackages())
                    .chargeableWeight(one.getChargeableWeight())
                    .amount(i.booked().taxable().add(i.booked().nonTaxable())).build());
        }
        // Flushed here: a shipment billed by someone else at the same moment fails on the unique key, not after the reply.
        lines = billShipments.saveAllAndFlush(lines);
        auditService.record(AuditAction.CASH_BILL_ISSUED, "CashBill", saved.getId(), Map.of(
                "billNumber", saved.getBillNumber(), "shipmentNumber", numbers(lines), "total", f.total().toPlainString()));
        return new View(saved, lines, read(saved.getChargeLines()), issuer, null);
    }

    /** Cancels the live bill the shipment is on (its number is not used again); all its shipments can then be billed anew. */
    @Transactional
    @PreAuthorize(ADMIN)
    public void cancel(UUID shipmentId, String reason) {
        UUID company = requireCompany();
        CashBill live = bills.findLive(company, shipmentId)
                .orElseThrow(() -> new ResourceNotFoundException("CashBill", shipmentId));
        String why = text(reason, null, 255, "reason");
        if (why == null) {
            throw new BusinessRuleException("Enter the reason for cancelling the bill.");
        }
        live.setStatus(CashBill.Status.CANCELLED);
        live.setCancelReason(why);
        bills.save(live);
        List<CashBillShipment> lines = billShipments.findByBill(company, live.getId());
        lines.forEach(l -> l.setLive(null));
        billShipments.saveAll(lines);
        auditService.record(AuditAction.CASH_BILL_CANCELLED, "CashBill", live.getId(), Map.of(
                "billNumber", live.getBillNumber(), "shipmentNumber", numbers(lines), "reason", why));
    }

    static String number(String fy, int no) {
        return "CB/%s/%04d".formatted(fy, no);
    }

    /** A shipment with what it was charged. {@code problem}: why it gets no cash bill; null when it does. */
    private record Item(Shipment shipment, Supply supply, CashBillTax.Figures booked, String problem) {
    }

    /**
     * A bill for the items with the asked GST. {@code figures}: null when a shipment has no charges. {@code charged}: GST was
     * charged on one of them at booking, so the whole bill has it, at that rate ({@code percent}).
     */
    private record Result(CashBillTax.Figures figures, String refusal, boolean charged, BigDecimal percent, Supply supply,
                          BigDecimal bookedTotal) {
    }

    private Item item(UUID company, Shipment s, CustomerBillingService.Issuer issuer) {
        Supply supply = supply(s, issuer);
        CashBillTax.Figures booked = charges.findByShipmentIdWithinCompany(s.getId(), company)
                .map(c -> figures(company, s, c, companyGstPercent(company), supply)).orElse(null);
        return new Item(s, supply, booked, problem(company, s, booked));
    }

    private List<Item> items(UUID company, List<UUID> shipmentIds, CustomerBillingService.Issuer issuer) {
        List<UUID> ids = shipmentIds == null ? List.of() : shipmentIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            throw new BusinessRuleException("Choose the shipments to bill.");
        }
        if (ids.size() > MAX_SHIPMENTS) {
            throw new BusinessRuleException("One bill can have at most " + MAX_SHIPMENTS + " shipments.");
        }
        return ids.stream().map(id -> {
            Item i = item(company, shipments.getById(id), issuer);
            return bills.findLive(company, id)
                    .map(b -> new Item(i.shipment(), i.supply(), i.booked(), "Already on bill " + b.getBillNumber() + ".")).orElse(i);
        }).toList();
    }

    /** {@code typed}: the rate asked for, null = none; {@code added}: the rate of GST that is added. */
    private Result result(List<Item> items, Boolean gst, BigDecimal typed, BigDecimal added, CustomerBillingService.Issuer issuer) {
        List<CashBillTax.Figures> booked = items.stream().map(Item::booked).filter(Objects::nonNull).toList();
        List<CashBillTax.Figures> charged = booked.stream().filter(b -> b.gst().signum() > 0).toList();
        List<CashBillTax.Figures> without = booked.stream().filter(b -> b.gst().signum() == 0).toList();
        boolean withGst = !charged.isEmpty() || Boolean.TRUE.equals(gst);
        BigDecimal percent = charged.isEmpty() ? added : charged.get(0).gstPercent();
        boolean oneState = items.stream().map(i -> Objects.toString(i.supply().code(), "")).distinct().count() == 1;
        Supply first = items.get(0).supply();
        Supply supply = oneState ? first : new Supply(null, "Several states", first.type());

        CashBillTax.Figures f = null;
        if (booked.size() == items.size()) {
            List<CashBillTax.Figures> parts = new ArrayList<>(charged);
            if (!without.isEmpty()) {
                CashBillTax.Figures sum = CashBillTax.sum(without, supply.intraState());
                parts.add(withGst ? CashBillTax.withGst(sum, percent, roundOffRule(), supply.intraState()) : sum);
            }
            f = CashBillTax.sum(parts, supply.intraState());
        }
        return new Result(f, refusal(items, charged, f, gst, typed, withGst, oneState, issuer), !charged.isEmpty(), percent, supply,
                booked.isEmpty() ? null : booked.stream().map(CashBillTax.Figures::total).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** Why these items cannot be on one bill with the asked GST; null when they can. */
    private static String refusal(List<Item> items, List<CashBillTax.Figures> charged, CashBillTax.Figures f, Boolean gst,
                                  BigDecimal typed, boolean withGst, boolean oneState, CustomerBillingService.Issuer issuer) {
        for (Item i : items) {
            if (i.problem() != null) {
                return items.size() == 1 ? i.problem() : i.shipment().getShipmentNumber() + ": " + i.problem();
            }
        }
        if (Boolean.FALSE.equals(gst) && !charged.isEmpty()) {
            return "GST was charged at booking, so the bill must show it.";
        }
        List<String> rates = charged.stream().map(c -> c.gstPercent().stripTrailingZeros().toPlainString() + "%").distinct().toList();
        if (rates.size() > 1) {
            return "These shipments were charged GST at different rates (" + String.join(", ", rates) + "). Bill each rate separately.";
        }
        if (typed != null && !charged.isEmpty() && charged.get(0).gstPercent().compareTo(typed) != 0) {
            return "GST was charged at booking at " + rates.get(0) + ", so the bill must show that rate.";
        }
        if (withGst && !oneState) {
            return "These shipments go to different states (" + items.stream().map(i -> i.supply().state()).distinct()
                    .collect(Collectors.joining(", ")) + "). A bill with GST covers one state: bill each state separately"
                    + (charged.isEmpty() ? ", or leave GST off." : ".");
        }
        if (withGst && f.gst().signum() == 0) {
            return "The company has no GST rate. Enter the GST %, or set it in the company settings.";
        }
        if (withGst && (issuer.gstNumber() == null || issuer.gstNumber().isBlank())) {
            return "A bill with GST needs the company's GSTIN, and there is no GSTIN yet. Add it in the company profile first.";
        }
        return null;
    }

    private static String normal(String name) {
        return name == null ? "" : name.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    private static String numbers(List<CashBillShipment> lines) {
        return lines.stream().map(CashBillShipment::getShipmentNumber).collect(Collectors.joining(", "));
    }

    private View view(UUID company, CashBill bill, CustomerBillingService.Issuer issuer, boolean check) {
        List<CashBillShipment> lines = billShipments.findByBill(company, bill.getId());
        return new View(bill, lines, read(bill.getChargeLines()), issuer, check ? changed(company, bill, lines, issuer) : null);
    }

    /** Why this booking gets no cash bill, whatever the GST; null when it does. */
    private String problem(UUID company, Shipment s, CashBillTax.Figures booked) {
        if (s.getStatus() == ShipmentStatus.CANCELLED) {
            return "This shipment is cancelled.";
        }
        if (s.isInternational()) {
            return "An international booking has no cash bill here.";
        }
        if (s.getBusinessCustomerId() != null
                || expenses.countLiveInvoiceLines(TimeOrderedUuid.toBytes(s.getId())) > 0) {
            return "This booking belongs to a business customer: bill it from Business Customer > Billing.";
        }
        String mode = paymentModes.findById(s.getPaymentModeId()).map(PaymentMode::getCode).orElse(null);
        if (!"PAID".equals(mode)) {
            return "Only a cash (Paid) booking gets a cash bill.";
        }
        boolean paymentDue = payments.findByShipmentWithinCompany(s.getId(), company)
                .filter(p -> p.getMethod() == ShipmentPayment.Method.RAZORPAY && !p.isPaid()).isPresent();
        if (paymentDue) {
            return "The Razorpay payment is still pending: take it first.";
        }
        if (booked == null || booked.total().signum() <= 0) {
            return "This booking has no charges to bill.";
        }
        return null;
    }

    /**
     * Compares the bill with its bookings as they are now. Read straight from the repository: the person looking may see the
     * bill's shipment without being allowed to open another branch's shipment on the same bill.
     */
    private String changed(UUID company, CashBill bill, List<CashBillShipment> lines, CustomerBillingService.Issuer issuer) {
        List<Item> items = new ArrayList<>();
        for (CashBillShipment l : lines) {
            Shipment s = shipmentRepository.findByIdWithinCompany(l.getShipmentId(), company).orElse(null);
            if (s == null) {
                return l.getShipmentNumber() + ": This shipment no longer exists.";
            }
            items.add(item(company, s, issuer));
        }
        if (items.isEmpty()) {
            return null;
        }
        // GST that was added on the bill is added again at the bill's own rate, so only a change of a booking shows.
        Result now = result(items, bill.getGstPercent().signum() > 0 ? true : null, null, bill.getGstPercent(), issuer);
        if (now.refusal() != null) {
            return now.refusal();
        }
        boolean same = bill.getTotalAmount().compareTo(now.figures().total()) == 0
                && bill.getTaxableAmount().compareTo(now.figures().taxable()) == 0;
        return same ? null : "The charges changed after this bill was issued (now ₹" + now.figures().total().toPlainString() + ").";
    }

    private CashBillTax.Figures figures(UUID company, Shipment s, ShipmentCharge charge, BigDecimal rate, Supply supply) {
        BigDecimal extra = expenses.findByShipment(company, s.getId()).stream()
                .map(ShipmentExpense::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return CashBillTax.of(charge, extra, rate, supply.intraState());
    }

    /** The rate of GST added on a bill: the one typed, else the booking rate, else (that is 0 when bookings carry none) the
     *  rate credit customers' invoices use. */
    private BigDecimal rate(BigDecimal typed, UUID company) {
        if (typed == null) {
            BigDecimal booking = companyGstPercent(company);
            return booking.signum() > 0 ? booking : percent(company, "customer_gst_percentage");
        }
        if (typed.signum() <= 0 || typed.compareTo(MAX_GST_PERCENT) > 0 || typed.stripTrailingZeros().scale() > 2) {
            throw new BusinessRuleException("The GST % is above 0 and at most 40, with up to 2 decimals.");
        }
        return typed;
    }

    /** The company's rounding of a booking's net amount, as {@code ShipmentServiceImpl} applies it. */
    private RoundingRule roundOffRule() {
        Object row = setting(requireCompany(), "round_off_rule");
        String stored = row == null ? null : row.toString();
        try {
            return stored == null || stored.isBlank() ? pricingProperties.getRoundingRule() : RoundingRule.valueOf(stored);
        } catch (IllegalArgumentException renamed) {
            return pricingProperties.getRoundingRule();
        }
    }

    /** The place of supply: the delivery pincode's state, else the company's own. */
    private record Supply(String code, String state, GstType type) {
        boolean intraState() {
            return type == GstType.CGST_SGST;
        }
    }

    private Supply supply(Shipment s, CustomerBillingService.Issuer issuer) {
        String company = issuer.stateCode();
        String code = InvoiceTax.stateCode(null, pincodeState(s.getDeliveryPincode()));
        if (code == null) {
            code = company;
        }
        GstType type = code == null || company == null || code.equals(company) ? GstType.CGST_SGST : GstType.IGST;
        return new Supply(code, code == null ? issuer.state() : InvoiceTax.stateName(code), type);
    }

    private String pincodeState(String pincode) {
        List<?> rows = em.createNativeQuery("SELECT st.name FROM master_pincodes p JOIN master_areas a ON a.id = p.area_id "
                        + "JOIN master_cities ci ON ci.id = a.city_id JOIN master_districts d ON d.id = ci.district_id "
                        + "JOIN master_states st ON st.id = d.state_id WHERE p.code = :p AND p.deleted = 0 ORDER BY p.created_at LIMIT 1")
                .setParameter("p", pincode).getResultList();
        return rows.isEmpty() || rows.get(0) == null ? null : rows.get(0).toString();
    }

    private BigDecimal companyGstPercent(UUID company) {
        return percent(company, "gst_percentage");
    }

    private BigDecimal percent(UUID company, String column) {
        Object row = setting(company, column);
        return row == null ? BigDecimal.ZERO : new BigDecimal(row.toString());
    }

    /** Read directly: {@code CompanySettingsService.get} creates a missing row, which a read-only view must not. */
    private Object setting(UUID company, String column) {
        List<?> rows = em.createNativeQuery("SELECT " + column + " FROM company_settings_config WHERE company_id = :c")
                .setParameter("c", TimeOrderedUuid.toBytes(company)).getResultList();
        return rows.isEmpty() ? null : rows.get(0);
    }

    static String gstin(String typed) {
        if (typed == null || typed.isBlank()) {
            return null;
        }
        String g = typed.trim().toUpperCase(Locale.ROOT);
        if (!GSTIN.matcher(g).matches() || InvoiceTax.stateName(g.substring(0, 2)) == null) {
            throw new BusinessRuleException("The GSTIN has 15 characters, like 27ABCDE1234F1Z5.");
        }
        return g;
    }

    private static String text(String typed, String fallback, int max, String what) {
        String v = typed == null || typed.isBlank() ? fallback : typed;
        if (v == null || v.isBlank()) {
            return null;
        }
        if (v.trim().length() > max) {
            throw new BusinessRuleException("The " + what + " can be at most " + max + " characters.");
        }
        return v.trim();
    }

    private String write(List<CashBillTax.Line> lines) {
        try {
            return json.writeValueAsString(lines);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not store the bill's charges", e);
        }
    }

    private List<BillLine> read(String stored) {
        try {
            return json.readValue(stored, new TypeReference<List<BillLine>>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not read the bill's charges", e);
        }
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException("No company is bound to this request."));
    }
}
