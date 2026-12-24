package com.courier.modules.cashbill.application;

import com.courier.modules.pricing.application.PricingProperties;
import com.courier.modules.pricing.domain.RoundingRule;
import com.courier.modules.cashbill.domain.CashBill;
import com.courier.modules.cashbill.domain.CashBillRepository;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The GST bill of a cash booking: payment mode Paid, no business customer (those are billed by
 * {@code customerbilling}), domestic. One live bill per shipment, in its own number series {@code CB/<FY>/<nnnn>}.
 * The bill keeps the figures it was issued with; when the booking changes afterwards the view says so, and the company
 * admin cancels the bill so a new one can be issued.
 *
 * <p>GST (owner, 2026-12-24): booking staff say whether the bill needs GST. One charged at booking always stays on the bill;
 * on a booking charged none it is added on top at the company's rate, on the bill only. CGST + SGST when the destination is in
 * the company's state, else IGST, unless they choose the other.
 */
@Service
@RequiredArgsConstructor
public class CashBillService {

    static final String WRITERS = "hasAnyRole('COMPANY_ADMIN', 'BRANCH_MANAGER', 'BOOKING_OPERATOR')";
    private static final String ADMIN = "hasRole('COMPANY_ADMIN')";
    private static final ZoneId BILLING_ZONE = ZoneId.of("Asia/Kolkata");
    /** The two ways GST is shown: halves within the company's state, or one amount to another state. */
    public enum GstType { CGST_SGST, IGST }

    private static final Pattern GSTIN = Pattern.compile("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]");

    private final CashBillRepository bills;
    private final ShipmentService shipments;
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

    /** {@code changed}: why the live bill no longer matches the booking; null when it does. */
    public record View(CashBill bill, List<BillLine> lines, CustomerBillingService.Issuer issuer, String changed) {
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

    /** {@code gst}: whether the bill needs GST, null = as charged at booking. {@code gstType} null = by the destination. */
    public record IssueCommand(String customerName, String customerAddress, String customerGstin, Boolean gst, GstType gstType) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(WRITERS)
    public State state(UUID shipmentId, Boolean gst, GstType gstType) {
        UUID company = requireCompany();
        Shipment s = shipments.getById(shipmentId);
        CashBill live = bills.findLive(company, shipmentId).orElse(null);
        CustomerBillingService.Issuer issuer = customerBilling.issuer();
        ShipmentCharge charge = charges.findByShipmentIdWithinCompany(shipmentId, company).orElse(null);
        BigDecimal rate = companyGstPercent(company);
        Supply supply = supply(s, issuer, gstType);
        CashBillTax.Figures booked = charge == null ? null : figures(company, s, charge, rate, supply);
        CashBillTax.Figures now = withChoice(booked, gst, rate, supply);
        String refusal = refusal(company, s, booked, now, gst, issuer);
        View current = live == null ? null
                : new View(live, read(live.getChargeLines()), issuer, changed(company, s, live, booked, issuer, supply));
        boolean charged = booked != null && booked.gst().signum() > 0;
        return new State(current, refusal, s.getSenderName(), s.getSenderAddress(), s.getSenderContact(),
                now == null ? null : now.taxable(), now == null ? null : now.gst(), now == null ? null : now.total(),
                charged, supply.type(), charged ? booked.gstPercent() : rate, supply.destination(),
                now == null ? null : now.nonTaxable(), now == null ? null : now.cgst(), now == null ? null : now.sgst(),
                now == null ? null : now.igst(), now == null ? null : now.roundOff(), booked == null ? null : booked.total());
    }

    /** Issues the shipment's bill dated today; the live bill unchanged when it already has one. */
    @Transactional
    @PreAuthorize(WRITERS)
    public View issue(UUID shipmentId, IssueCommand command) {
        UUID company = requireCompany();
        Shipment s = shipments.getById(shipmentId);
        CustomerBillingService.Issuer issuer = customerBilling.issuer();
        CashBill live = bills.findLive(company, shipmentId).orElse(null);
        if (live != null) {
            return new View(live, read(live.getChargeLines()), issuer, null);
        }
        String gstin = gstin(command.customerGstin());
        ShipmentCharge charge = charges.findByShipmentIdWithinCompany(shipmentId, company).orElse(null);
        BigDecimal rate = companyGstPercent(company);
        Supply supply = supply(s, issuer, command.gstType());
        CashBillTax.Figures booked = charge == null ? null : figures(company, s, charge, rate, supply);
        CashBillTax.Figures f = withChoice(booked, command.gst(), rate, supply);
        String refusal = refusal(company, s, booked, f, command.gst(), issuer);
        if (refusal != null) {
            throw new BusinessRuleException(refusal);
        }
        Place place = place(s, issuer, supply, gstin, f.gst().signum() > 0);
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
                .shipmentId(shipmentId).shipmentNumber(s.getShipmentNumber())
                .billNumber(number(fy, no)).seriesFy(fy).seriesNo(no).billDate(today).status(CashBill.Status.ISSUED)
                .customerName(name).customerAddress(text(command.customerAddress(), s.getSenderAddress(), 500, "address"))
                .customerMobile(s.getSenderContact()).customerGstin(gstin)
                .supplyStateCode(place.code()).supplyState(place.name())
                .chargeLines(write(f.lines())).taxableAmount(f.taxable()).nonTaxableAmount(f.nonTaxable())
                .gstPercent(f.gstPercent()).cgstAmount(f.cgst()).sgstAmount(f.sgst()).igstAmount(f.igst())
                .roundOff(f.roundOff()).totalAmount(f.total()).build());
        auditService.record(AuditAction.CASH_BILL_ISSUED, "CashBill", saved.getId(), Map.of(
                "billNumber", saved.getBillNumber(), "shipmentNumber", s.getShipmentNumber(),
                "total", f.total().toPlainString()));
        return new View(saved, read(saved.getChargeLines()), issuer, null);
    }

    /** Cancels the live bill (its number is not used again); the shipment can then be billed anew. */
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
        auditService.record(AuditAction.CASH_BILL_CANCELLED, "CashBill", live.getId(), Map.of(
                "billNumber", live.getBillNumber(), "shipmentNumber", live.getShipmentNumber(), "reason", why));
    }

    static String number(String fy, int no) {
        return "CB/%s/%04d".formatted(fy, no);
    }

    /** Why this booking gets no cash bill; null when it does. */
    private String refusal(UUID company, Shipment s, CashBillTax.Figures booked, CashBillTax.Figures f, Boolean gst,
                           CustomerBillingService.Issuer issuer) {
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
        if (f == null || f.total().signum() <= 0) {
            return "This booking has no charges to bill.";
        }
        if (Boolean.FALSE.equals(gst) && booked.gst().signum() > 0) {
            return "GST was charged on this booking, so the bill must show it.";
        }
        if (Boolean.TRUE.equals(gst) && f.gst().signum() == 0) {
            return "The company has no GST rate. Set the GST percentage in the company settings first.";
        }
        if (f.gst().signum() > 0 && (issuer.gstNumber() == null || issuer.gstNumber().isBlank())) {
            return "A bill with GST needs the company's GSTIN, and there is no GSTIN yet. Add it in the company profile first.";
        }
        return null;
    }

    private String changed(UUID company, Shipment s, CashBill bill, CashBillTax.Figures booked, CustomerBillingService.Issuer issuer,
                           Supply supply) {
        // GST that was added on the bill is added again at the bill's own rate, so only a change of the booking shows.
        boolean added = booked != null && booked.gst().signum() == 0 && bill.getGstPercent().signum() > 0;
        CashBillTax.Figures now = added ? CashBillTax.withGst(booked, bill.getGstPercent(), roundOffRule(), supply.intraState()) : booked;
        String refusal = refusal(company, s, booked, now, null, issuer);
        if (refusal != null) {
            return refusal;
        }
        boolean same = bill.getTotalAmount().compareTo(now.total()) == 0
                && bill.getTaxableAmount().compareTo(now.taxable()) == 0;
        return same ? null : "The booking's charges changed after this bill was issued (now ₹" + now.total().toPlainString() + ").";
    }

    private CashBillTax.Figures figures(UUID company, Shipment s, ShipmentCharge charge, BigDecimal rate, Supply supply) {
        BigDecimal extra = expenses.findByShipment(company, s.getId()).stream()
                .map(ShipmentExpense::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return CashBillTax.of(charge, extra, rate, supply.intraState());
    }

    /** The booking's figures, with GST added when it is asked for and none was charged. */
    private CashBillTax.Figures withChoice(CashBillTax.Figures booked, Boolean gst, BigDecimal rate, Supply supply) {
        return booked == null || !Boolean.TRUE.equals(gst) || booked.gst().signum() > 0 ? booked
                : CashBillTax.withGst(booked, rate, roundOffRule(), supply.intraState());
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

    /** {@code destinationCode}: the delivery pincode's state, else the company's own; {@code destination}: its name. */
    private record Supply(String destinationCode, String destination, GstType type) {
        boolean intraState() {
            return type == GstType.CGST_SGST;
        }
    }

    private Supply supply(Shipment s, CustomerBillingService.Issuer issuer, GstType chosen) {
        String company = issuer.stateCode();
        String code = InvoiceTax.stateCode(null, pincodeState(s.getDeliveryPincode()));
        if (code == null) {
            code = company;
        }
        GstType type = chosen != null ? chosen
                : code == null || company == null || code.equals(company) ? GstType.CGST_SGST : GstType.IGST;
        return new Supply(code, code == null ? issuer.state() : InvoiceTax.stateName(code), type);
    }

    private record Place(String code, String name) {
    }

    /**
     * The place of supply printed on the bill: the destination, or, when the other GST type was chosen, a state that goes with
     * it. CGST + SGST is the company's own state; IGST the customer's (from the GSTIN) or the pickup's, whichever is another state.
     */
    private Place place(Shipment s, CustomerBillingService.Issuer issuer, Supply supply, String gstin, boolean hasGst) {
        String company = issuer.stateCode();
        if (!hasGst || company == null || supply.intraState() == company.equals(supply.destinationCode())) {
            return new Place(supply.destinationCode(), supply.destination());
        }
        if (supply.intraState()) {
            return new Place(company, InvoiceTax.stateName(company));
        }
        String other = Stream.of(gstin == null ? "" : gstin.substring(0, 2),
                        Objects.toString(InvoiceTax.stateCode(null, pincodeState(s.getPickupPincode())), ""))
                .filter(c -> !c.isEmpty() && !c.equals(company)).findFirst()
                .orElseThrow(() -> new BusinessRuleException("IGST is for another state, and this shipment and customer are in "
                        + InvoiceTax.stateName(company) + ". Choose CGST + SGST, or enter the customer's GSTIN of another state."));
        return new Place(other, InvoiceTax.stateName(other));
    }

    private String pincodeState(String pincode) {
        List<?> rows = em.createNativeQuery("SELECT st.name FROM master_pincodes p JOIN master_areas a ON a.id = p.area_id "
                        + "JOIN master_cities ci ON ci.id = a.city_id JOIN master_districts d ON d.id = ci.district_id "
                        + "JOIN master_states st ON st.id = d.state_id WHERE p.code = :p AND p.deleted = 0 ORDER BY p.created_at LIMIT 1")
                .setParameter("p", pincode).getResultList();
        return rows.isEmpty() || rows.get(0) == null ? null : rows.get(0).toString();
    }

    private BigDecimal companyGstPercent(UUID company) {
        Object row = setting(company, "gst_percentage");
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
