package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.ApprovalStatus;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.EmailStatus;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLineRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoicePayment;
import com.courier.modules.customerbilling.domain.CustomerInvoicePaymentRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceSettings;
import com.courier.modules.customerbilling.domain.CustomerInvoiceSettingsRepository;
import com.courier.modules.customerbilling.domain.InvoiceSource;
import com.courier.modules.customerbilling.domain.InvoiceStatus;
import com.courier.modules.customerbilling.domain.PaymentMethod;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Admin-facing invoice operations over {@link CustomerInvoiceGenerator}. Customer display data is
 * read with plain SQL (the customer module's service is gated for interactive callers and this
 * module only needs a few columns), always scoped to the bound company.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerBillingServiceImpl implements CustomerBillingService {

    private static final String ENTITY = "CustomerInvoice";
    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    /** Taking a shipment off a proforma: the Company Admin, or staff given the billing-update permission. */
    private static final String LINE_EDITORS = ADMIN + " or hasAuthority('CUSTOMER_BILLING_UPDATE')";
    private static final int MAX_PROOF_BYTES = 10 * 1024 * 1024;

    /**
     * Newest first in series order: final invoices by financial year, month (April first) and running number, then
     * proformas by their PF number, then older invoices (before the series) by date and number.
     */
    static final java.util.Comparator<CustomerInvoice> SERIES_ORDER = java.util.Comparator
            .comparing((CustomerInvoice i) -> i.getSeriesFy() == null ? "" : i.getSeriesFy())
            .thenComparing(i -> InvoiceTax.monthInYear(i.getSeriesMonth()))
            .thenComparing(i -> i.getSeriesNo() == null ? 0 : i.getSeriesNo())
            .thenComparing(i -> i.getProformaNumber() != null && i.getProformaNumber().startsWith("PF/") ? i.getProformaNumber() : "")
            .thenComparing(CustomerInvoice::getInvoiceDate)
            .thenComparing(CustomerInvoice::getInvoiceNumber)
            .reversed();

    private final CustomerInvoiceRepository invoices;
    private final CustomerInvoiceLineRepository lines;
    private final CustomerInvoicePaymentRepository payments;
    private final CustomerInvoiceGenerator generator;
    private final BillingCycleService cycleService;
    private final InvoiceEmailSender emailSender;
    private final FileStoragePort storage;
    private final AuditService auditService;
    private final CustomerInvoiceSettingsRepository settingsRepository;

    @PersistenceContext
    private EntityManager em;

    private com.courier.modules.company.domain.CompanySettingsRepository companySettings;

    @org.springframework.beans.factory.annotation.Autowired
    void setCompanySettings(com.courier.modules.company.domain.CompanySettingsRepository companySettings) {
        this.companySettings = companySettings;
    }

    /** The booking an edit from a proforma changes (IS015). Lazy: the shipment module is a large graph of its own. */
    private com.courier.modules.shipment.application.ShipmentService shipmentService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setShipmentService(@org.springframework.context.annotation.Lazy com.courier.modules.shipment.application.ShipmentService shipmentService) {
        this.shipmentService = shipmentService;
    }

    private com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort pincodes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPincodes(com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort pincodes) {
        this.pincodes = pincodes;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public List<InvoiceSummary> search(UUID customerId, InvoiceStatus status, ApprovalStatus approval, LocalDate from, LocalDate to, String search) {
        UUID company = requireCompany();
        String pattern = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase() + "%";
        List<CustomerInvoice> found = new java.util.ArrayList<>(invoices.search(company, customerId, status, approval, from, to, pattern));
        found.sort(SERIES_ORDER);
        Map<UUID, String[]> names = customerNames(company);
        return found.stream().map(i -> {
            String[] c = names.getOrDefault(i.getCustomerId(), new String[3]);
            return new InvoiceSummary(i, c[0], i.balance(), c[1], c[2]);
        }).toList();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public InvoiceView get(UUID invoiceId) {
        UUID company = requireCompany();
        return view(company, load(invoiceId, company));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public UnbilledSummary unbilled(UUID customerId, LocalDate from, LocalDate asOf) {
        requireCompany();
        List<CustomerInvoiceGenerator.Unbilled> items = generator.unbilled(customerId, from, asOf == null ? today() : asOf);
        int qty = 0;
        BigDecimal weight = BigDecimal.ZERO, amount = BigDecimal.ZERO, prepaid = BigDecimal.ZERO;
        for (CustomerInvoiceGenerator.Unbilled u : items) {
            qty += u.quantity(); weight = weight.add(u.weight()); amount = amount.add(u.amount());
            prepaid = prepaid.add(u.prepaidAmount());
        }
        // Unbilled bookings before the chosen start date would be left out of this invoice: say how many.
        int before = from == null ? 0 : generator.unbilled(customerId, null, from.minusDays(1)).size();
        return new UnbilledSummary(customerId, items.size(), qty, weight, amount, prepaid, before,
                generator.ratePending(customerId, from, asOf == null ? today() : asOf));
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceView generate(UUID customerId, LocalDate from, LocalDate asOf) {
        UUID company = requireCompany();
        CustomerInvoice invoice = generator.generate(customerId, from, asOf == null ? today() : asOf, InvoiceSource.MANUAL)
                .orElseThrow(() -> new BusinessRuleException(from == null
                        ? "This customer has no unbilled bookings up to that date."
                        : "This customer has no unbilled bookings between those dates."));
        return view(company, invoice);
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceView generate(UUID customerId, LocalDate from, LocalDate asOf, java.util.Set<UUID> shipmentIds) {
        if (shipmentIds == null) {
            return generate(customerId, from, asOf);
        }
        if (shipmentIds.isEmpty()) {
            throw new BusinessRuleException("Choose at least one shipment to bill.");
        }
        UUID company = requireCompany();
        CustomerInvoice invoice = generator.generate(customerId, from, asOf == null ? today() : asOf, InvoiceSource.MANUAL,
                shipmentIds, null).orElse(null);
        int billed = invoice == null ? 0 : invoice.getShipmentsCount();
        if (billed != shipmentIds.size()) {
            // Thrown inside the transaction: the proforma for the others is not kept.
            throw new BusinessRuleException(("%d of the %d chosen shipments can no longer be billed (already on an invoice, "
                    + "cancelled or without a rate). Refresh the list and choose again.")
                    .formatted(shipmentIds.size() - billed, shipmentIds.size()));
        }
        return view(company, invoice);
    }

    @Override
    @PreAuthorize(ADMIN)
    public int runCycleNow() {
        requireCompany();
        return cycleService.runForBoundCompany(today());
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceView recordPayment(UUID invoiceId, BigDecimal amount, LocalDate paidOn, PaymentMethod method,
                                     String reference, String remarks, String proofUrl, String proofName) {
        UUID company = requireCompany();
        CustomerInvoice invoice = load(invoiceId, company);
        invoice.requireApproved();
        invoice.applyPayment(amount);
        invoices.save(invoice);
        payments.save(CustomerInvoicePayment.builder().invoiceId(invoice.getId()).amount(amount)
                .paidOn(paidOn == null ? today() : paidOn).method(method == null ? PaymentMethod.OTHER : method)
                .reference(blankToNull(reference)).remarks(blankToNull(remarks))
                .proofUrl(blankToNull(proofUrl)).proofName(blankToNull(proofName)).build());
        log.info("Payment {} recorded on invoice {} in company {} by {}", amount, invoice.getInvoiceNumber(), company, actor());
        auditService.record(AuditAction.CUSTOMER_INVOICE_PAYMENT_RECORDED, ENTITY, invoice.getId(),
                Map.of("invoiceNumber", invoice.getInvoiceNumber(), "amount", amount.toPlainString()));
        return view(company, invoice);
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceView markPaid(UUID invoiceId, LocalDate paidOn, PaymentMethod method, String reference, String remarks,
                                String proofUrl, String proofName) {
        UUID company = requireCompany();
        CustomerInvoice invoice = load(invoiceId, company);
        if (invoice.balance().signum() == 0) {
            throw new BusinessRuleException("This invoice has nothing outstanding.");
        }
        return recordPayment(invoiceId, invoice.balance(), paidOn, method, reference, remarks, proofUrl, proofName);
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceView reversePayment(UUID invoiceId, UUID paymentId) {
        UUID company = requireCompany();
        CustomerInvoice invoice = load(invoiceId, company);
        CustomerInvoicePayment payment = payments.findOne(paymentId, invoice.getId(), company)
                .orElseThrow(() -> new ResourceNotFoundException("CustomerInvoicePayment", paymentId));
        invoice.reversePayment(payment.getAmount());
        invoices.save(invoice);
        payment.softDelete(SecurityUtils.getCurrentUserId().orElse(null));
        payments.save(payment);
        log.warn("Payment {} on invoice {} reversed in company {} by {}", payment.getAmount(), invoice.getInvoiceNumber(), company, actor());
        auditService.record(AuditAction.CUSTOMER_INVOICE_PAYMENT_REVERSED, ENTITY, invoice.getId(),
                Map.of("invoiceNumber", invoice.getInvoiceNumber(), "amount", payment.getAmount().toPlainString()));
        return view(company, invoice);
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceView attachProof(UUID invoiceId, UUID paymentId, String proofUrl, String proofName) {
        UUID company = requireCompany();
        CustomerInvoice invoice = load(invoiceId, company);
        CustomerInvoicePayment payment = payments.findOne(paymentId, invoice.getId(), company)
                .orElseThrow(() -> new ResourceNotFoundException("CustomerInvoicePayment", paymentId));
        if (blankToNull(proofUrl) == null) {
            throw new BusinessRuleException("Upload the proof file first.");
        }
        payment.setProofUrl(proofUrl.trim());
        payment.setProofName(blankToNull(proofName));
        payments.save(payment);
        auditService.record(AuditAction.CUSTOMER_INVOICE_PROOF_ATTACHED, ENTITY, invoice.getId(),
                Map.of("invoiceNumber", invoice.getInvoiceNumber(), "paymentId", paymentId.toString()));
        return view(company, invoice);
    }

    @Override
    @PreAuthorize(ADMIN)
    public UploadedProof uploadProof(UUID invoiceId, byte[] content, String originalName, String contentType) {
        UUID company = requireCompany();
        load(invoiceId, company);
        if (content == null || content.length == 0) {
            throw new BusinessRuleException("The uploaded file is empty.");
        }
        if (content.length > MAX_PROOF_BYTES) {
            throw new BusinessRuleException("The proof file is too large (max 10 MB).");
        }
        String type = contentType == null ? "" : contentType.toLowerCase();
        if (!(type.startsWith("image/") || type.equals("application/pdf"))) {
            throw new BusinessRuleException("The proof must be an image or a PDF.");
        }
        String safe = (originalName == null ? "proof" : originalName).replaceAll("[^A-Za-z0-9._-]", "_");
        String key = UUID.randomUUID() + "-" + safe;
        FileStoragePort.StoredFile stored = storage.upload(new FileStoragePort.UploadRequest(content, key, contentType,
                "customer-invoice-proof/" + company + "/" + invoiceId));
        return new UploadedProof(stored.url(), originalName == null ? safe : originalName);
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceView approve(UUID invoiceId) {
        UUID company = requireCompany();
        CustomerInvoice invoice = load(invoiceId, company);
        if (invoice.isApproved()) {
            return view(company, invoice);
        }
        invoice.requireProforma();
        // The final invoice bills the bookings as they are now: edits made since the proforma are carried over.
        generator.refresh(invoice);
        String proforma = invoice.getInvoiceNumber();
        LocalDate date = invoice.getInvoiceDate();
        InvoiceTax.Series series;
        if (invoice.getPlannedInvoiceNumber() != null) {
            series = checkFinalNumber(company, invoice.getPlannedInvoiceNumber(), date, invoice.getId());
        } else {
            String fy = InvoiceTax.financialYear(date);
            int no = nextSeriesNo(company, fy, InvoiceTax.month(date));
            series = new InvoiceTax.Series(fy, InvoiceTax.month(date), no);
        }
        String number = InvoiceTax.finalNumber(series.fy(), date, series.no());
        if (invoices.countNumber(TimeOrderedUuid.toBytes(company), number) > 0) {
            throw new BusinessRuleException("Invoice number %s is already used. Edit the proforma to choose another.".formatted(number));
        }
        if (invoice.getProformaNumber() == null) {
            invoice.setProformaNumber(proforma);
        }
        invoice.setInvoiceNumber(number);
        invoice.setSeriesFy(series.fy());
        invoice.setSeriesMonth(InvoiceTax.month(date));
        invoice.setSeriesNo(series.no());
        invoice.setPlannedInvoiceNumber(null);
        invoice.setFinalizedAt(java.time.Instant.now());
        invoice.approve(SecurityUtils.getCurrentUserId().orElse(null));
        invoices.save(invoice);
        advanceSeries(company, series.fy(), InvoiceTax.month(date), series.no());
        log.info("Proforma {} became final invoice {} in company {} by {}", proforma, number, company, actor());
        auditService.record(AuditAction.CUSTOMER_INVOICE_APPROVED, ENTITY, invoice.getId(),
                Map.of("invoiceNumber", number, "proformaNumber", invoice.getProformaNumber()));
        if (invoiceEmailOn(company)) {
            sendEmail(company, invoice);
        }
        return view(company, invoice);
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceView updateProforma(UUID invoiceId, ProformaEdit edit) {
        UUID company = requireCompany();
        CustomerInvoice invoice = load(invoiceId, company);
        invoice.requireProforma();
        LocalDate date = edit.invoiceDate() == null ? invoice.getInvoiceDate() : edit.invoiceDate();
        if (date.isAfter(today().plusDays(1))) {
            throw new BusinessRuleException("The invoice date cannot be in the future.");
        }
        if (edit.creditDays() != null && (edit.creditDays() < 0 || edit.creditDays() > 365)) {
            throw new BusinessRuleException("The credit period must be between 0 and 365 days.");
        }
        String planned = blankToNull(edit.invoiceNumber());
        if (planned != null) {
            InvoiceTax.Series series = checkFinalNumber(company, planned, date, invoice.getId());
            planned = InvoiceTax.finalNumber(series.fy(), date, series.no());
        }
        invoice.setInvoiceDate(date);
        invoice.setPlannedInvoiceNumber(planned);
        invoice.setPoNumber(cut(blankToNull(edit.poNumber()), 50));
        invoice.setPoDate(edit.poDate());
        invoice.setVendorCode(cut(blankToNull(edit.vendorCode()), 50));
        // The IRN is one unbroken code: spaces and line breaks come from copying it out of the portal or a PDF.
        invoice.setIrn(edit.irn() == null ? null : blankToNull(edit.irn().replaceAll("\\s+", "")));
        invoice.setAckNo(blankToNull(edit.ackNo()));
        invoice.setAckDate(edit.ackDate());
        invoice.setSignedQr(edit.signedQr() == null ? null : blankToNull(edit.signedQr().strip()));
        if (edit.creditDays() != null) {
            invoice.setCreditDays(edit.creditDays());
        }
        invoice.setRemarks(cut(blankToNull(edit.remarks()), 255));
        generator.refresh(invoice);
        auditService.record(AuditAction.CUSTOMER_INVOICE_UPDATED, ENTITY, invoice.getId(),
                Map.of("invoiceNumber", invoice.getInvoiceNumber(), "plannedNumber", planned == null ? "" : planned,
                        "invoiceDate", date.toString()));
        return view(company, invoice);
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceView refreshProforma(UUID invoiceId) {
        UUID company = requireCompany();
        CustomerInvoice invoice = load(invoiceId, company);
        if (invoice.isProforma()) {
            generator.refresh(invoice);
        }
        return view(company, invoice);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public String suggestFinalNumber(LocalDate invoiceDate) {
        UUID company = requireCompany();
        LocalDate date = invoiceDate == null ? today() : invoiceDate;
        String fy = InvoiceTax.financialYear(date);
        return InvoiceTax.finalNumber(fy, date, nextSeriesNo(company, fy, InvoiceTax.month(date)));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN)
    public InvoiceSettingsView settings() {
        UUID company = requireCompany();
        CustomerInvoiceSettings s = settingsRepository.findForCompany(company).orElseGet(CustomerInvoiceSettings::new);
        String fy = InvoiceTax.financialYear(today());
        return settingsView(s, InvoiceTax.finalNumber(fy, today(), nextSeriesNo(company, fy, InvoiceTax.month(today()))));
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceSettingsView updateSettings(InvoiceSettingsView in) {
        UUID company = requireCompany();
        if (in.nextInvoiceNo() < 1) {
            throw new BusinessRuleException("The next invoice number must be 1 or more.");
        }
        if (in.defaultCreditDays() < 0 || in.defaultCreditDays() > 365) {
            throw new BusinessRuleException("The credit period must be between 0 and 365 days.");
        }
        String fy = InvoiceTax.financialYear(today());
        String month = InvoiceTax.month(today());
        Integer used = invoices.maxSeriesNo(TimeOrderedUuid.toBytes(company), fy, month);
        if (used != null && in.nextInvoiceNo() <= used) {
            throw new BusinessRuleException("Invoice %s is already used this month. The next number must be %d or more."
                    .formatted(InvoiceTax.finalNumber(fy, today(), used), used + 1));
        }
        CustomerInvoiceSettings s = settingsRepository.findForCompany(company).orElseGet(() -> {
            CustomerInvoiceSettings fresh = new CustomerInvoiceSettings();
            fresh.setCompanyId(company);
            return fresh;
        });
        s.setNextInvoiceNo(in.nextInvoiceNo());
        s.setNextInvoiceFy(fy);
        s.setNextInvoiceMonth(month);
        s.setDefaultCreditDays(in.defaultCreditDays());
        s.setMsmeRegNo(cut(blankToNull(in.msmeRegNo()), 50));
        s.setPanNumber(blankToNull(in.panNumber()) == null ? null : cut(in.panNumber().trim().toUpperCase(java.util.Locale.ROOT), 10));
        s.setGstNumber(blankToNull(in.gstNumber()) == null ? null : cut(in.gstNumber().trim().toUpperCase(java.util.Locale.ROOT), 15));
        s.setBankAccountNo(cut(blankToNull(in.bankAccountNo()), 40));
        s.setBankIfsc(cut(blankToNull(in.bankIfsc()) == null ? null : in.bankIfsc().trim().toUpperCase(java.util.Locale.ROOT), 20));
        s.setBankName(cut(blankToNull(in.bankName()), 100));
        s.setBankBranch(cut(blankToNull(in.bankBranch()), 150));
        s.setSacCode(blankToNull(in.sacCode()) == null ? CustomerInvoiceSettings.DEFAULT_SAC : cut(in.sacCode().trim(), 10));
        s.setServiceDescription(blankToNull(in.serviceDescription()) == null ? CustomerInvoiceSettings.DEFAULT_DESCRIPTION
                : cut(in.serviceDescription().trim(), 100));
        s.setTerms(blankToNull(in.terms()));
        s.setInvoicePhone(cut(blankToNull(in.invoicePhone()), 30));
        s.setInvoiceEmail(cut(blankToNull(in.invoiceEmail()), 150));
        s.setInvoiceWebsite(cut(blankToNull(in.invoiceWebsite()), 150));
        settingsRepository.save(s);
        auditService.record(AuditAction.CUSTOMER_INVOICE_SETTINGS_UPDATED, "CustomerInvoiceSettings", s.getId(),
                Map.of("nextInvoiceNo", in.nextInvoiceNo(), "financialYear", fy, "month", month));
        return settingsView(s, InvoiceTax.finalNumber(fy, today(), nextSeriesNo(company, fy, InvoiceTax.month(today()))));
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceSettingsView uploadStamp(byte[] bytes) {
        return writeStamp(com.courier.shared.image.LogoImages.toDataUrl(bytes, "stamp"), "uploaded");
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceSettingsView removeStamp() {
        return writeStamp(null, "removed");
    }

    private InvoiceSettingsView writeStamp(String dataUrl, String what) {
        UUID company = requireCompany();
        CustomerInvoiceSettings s = settingsRepository.findForCompany(company).orElseGet(() -> {
            CustomerInvoiceSettings fresh = new CustomerInvoiceSettings();
            fresh.setCompanyId(company);
            return fresh;
        });
        s.setStampDataUrl(dataUrl);
        settingsRepository.save(s);
        auditService.record(AuditAction.CUSTOMER_INVOICE_SETTINGS_UPDATED, "CustomerInvoiceSettings", s.getId(),
                Map.of("stamp", what));
        String fy = InvoiceTax.financialYear(today());
        return settingsView(s, InvoiceTax.finalNumber(fy, today(), nextSeriesNo(company, fy, InvoiceTax.month(today()))));
    }

    @Override
    @Transactional
    @PreAuthorize(LINE_EDITORS)
    public InvoiceView removeLine(UUID invoiceId, UUID lineId) {
        UUID company = requireCompany();
        CustomerInvoice invoice = load(invoiceId, company);
        CustomerInvoiceLine removed = generator.removeLine(invoice, lineId);
        log.info("Shipment {} taken off proforma {} in company {} by {}", removed.getShipmentNumber(),
                invoice.getInvoiceNumber(), company, actor());
        auditService.record(AuditAction.CUSTOMER_INVOICE_UPDATED, ENTITY, invoice.getId(),
                Map.of("invoiceNumber", invoice.getInvoiceNumber(), "removedShipment", removed.getShipmentNumber(),
                        "shipmentId", removed.getShipmentId().toString(), "total", invoice.getTotalAmount().toPlainString()));
        return view(company, invoice);
    }

    @Override
    @Transactional
    @PreAuthorize(LINE_EDITORS)
    public InvoiceView editLineBooking(UUID invoiceId, UUID lineId,
                                       com.courier.modules.shipment.application.ShipmentService.InvoiceBookingEdit edit) {
        UUID company = requireCompany();
        CustomerInvoice invoice = load(invoiceId, company);
        invoice.requireProforma();
        CustomerInvoiceLine line = lines.findByInvoice(company, invoice.getId()).stream()
                .filter(l -> l.getId().equals(lineId)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("CustomerInvoiceLine", lineId));
        BigDecimal before = invoice.getTotalAmount();
        shipmentService.editFromInvoice(line.getShipmentId(), invoice.getInvoiceNumber(), edit);
        generator.refresh(invoice);
        log.info("Booking {} edited from proforma {} in company {} by {}", line.getShipmentNumber(),
                invoice.getInvoiceNumber(), company, actor());
        Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("invoiceNumber", invoice.getInvoiceNumber());
        details.put("editedShipment", line.getShipmentNumber());
        details.put("shipmentId", line.getShipmentId().toString());
        details.put("previousTotal", String.valueOf(before));
        details.put("total", String.valueOf(invoice.getTotalAmount()));
        auditService.record(AuditAction.CUSTOMER_INVOICE_UPDATED, ENTITY, invoice.getId(), details);
        return view(company, invoice);
    }

    /**
     * The next running number in a month's series (2026-27, JAN; every month starts again at 1): one a cancelled invoice
     * gave back, else after the highest used, and not below the number set in the settings for that month.
     */
    private int nextSeriesNo(UUID company, String fy, String month) {
        byte[] c = TimeOrderedUuid.toBytes(company);
        int from = 1;
        CustomerInvoiceSettings s = settingsRepository.findForCompany(company).orElse(null);
        if (s != null && fy.equals(s.getNextInvoiceFy()) && month.equals(s.getNextInvoiceMonth())) {
            from = Math.max(from, s.getNextInvoiceNo());
        }
        List<Integer> released = invoices.cancelledNumbers(c, fy + "/" + month + "/%").stream()
                .map(InvoiceTax::releasedNo).flatMap(java.util.Optional::stream).toList();
        return InvoiceTax.nextNo(invoices.seriesNumbers(c, fy, month), released, from);
    }

    /** After a final invoice takes a number, the settings' next number moves past it (same month). */
    private void advanceSeries(UUID company, String fy, String month, int no) {
        CustomerInvoiceSettings s = settingsRepository.findForCompany(company).orElse(null);
        if (s == null || !fy.equals(s.getNextInvoiceFy()) || !month.equals(s.getNextInvoiceMonth())) {
            return;
        }
        if (s.getNextInvoiceNo() <= no) {
            s.setNextInvoiceNo(no + 1);
            settingsRepository.save(s);
        }
    }

    /** A final number typed on a proforma: the series pattern, the invoice date's FY and month, and not used by another final invoice. */
    private InvoiceTax.Series checkFinalNumber(UUID company, String number, LocalDate date, UUID invoiceId) {
        InvoiceTax.Series series = InvoiceTax.parse(number).orElseThrow(() -> new BusinessRuleException(
                "Use the invoice series format %s.".formatted(suggestFinalNumber(date))));
        String fy = InvoiceTax.financialYear(date);
        if (!fy.equals(series.fy())) {
            throw new BusinessRuleException("The invoice date %s is in financial year %s; the number must start with %s/."
                    .formatted(date, fy, fy));
        }
        String month = InvoiceTax.month(date);
        if (series.month() != null && !month.equals(series.month())) {
            throw new BusinessRuleException("The invoice date is in %s; the number must read %s/%s/%d."
                    .formatted(month, fy, month, series.no()));
        }
        if (invoices.countSeries(TimeOrderedUuid.toBytes(company), fy, month, series.no()) > 0) {
            throw new BusinessRuleException("Invoice %s is already used. The next free number is %s."
                    .formatted(InvoiceTax.finalNumber(fy, date, series.no()), suggestFinalNumber(date)));
        }
        return series;
    }

    private static InvoiceSettingsView settingsView(CustomerInvoiceSettings s, String nextNumber) {
        return new InvoiceSettingsView(s.getNextInvoiceNo(), s.getNextInvoiceFy(), s.getDefaultCreditDays(), s.getMsmeRegNo(),
                s.getBankAccountNo(), s.getBankIfsc(), s.getBankName(), s.getBankBranch(),
                s.getSacCode() == null ? CustomerInvoiceSettings.DEFAULT_SAC : s.getSacCode(),
                s.getServiceDescription() == null ? CustomerInvoiceSettings.DEFAULT_DESCRIPTION : s.getServiceDescription(),
                s.getTerms(), nextNumber, s.getInvoicePhone(), s.getInvoiceEmail(), s.getInvoiceWebsite(), s.getStampDataUrl(),
                s.getPanNumber(), s.getGstNumber());
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceView resendEmail(UUID invoiceId) {
        UUID company = requireCompany();
        CustomerInvoice invoice = load(invoiceId, company);
        if (!invoice.isApproved()) {
            throw new BusinessRuleException("Only an approved invoice is e-mailed to the customer.");
        }
        sendEmail(company, invoice);
        return view(company, invoice);
    }

    @Override
    public String proofLink(String storedUrl) {
        return storedUrl == null ? null : storage.presignGet(storedUrl, java.time.Duration.ofHours(1));
    }

    /** Company Settings → Notification: is the invoice e-mailed when it is made final? Off unless switched on. */
    private boolean invoiceEmailOn(UUID company) {
        return companySettings != null && companySettings.findByCompanyId(company)
                .map(com.courier.modules.company.domain.CompanySettings::isInvoiceEmailEnabled).orElse(false);
    }

    /** Best effort: a mail failure never undoes the approval; it is recorded on the invoice for a retry. */
    private void sendEmail(UUID company, CustomerInvoice invoice) {
        CustomerInfo customer = customerInfo(company, invoice.getCustomerId());
        if (customer.email() == null || customer.email().isBlank()) {
            invoice.setEmailStatus(EmailStatus.NO_EMAIL);
            invoice.setEmailTo(null);
            invoice.setEmailError("The customer has no e-mail address on file.");
        } else {
            InvoiceEmailSender.Result result = emailSender.send(company, invoice,
                    lines.findByInvoice(company, invoice.getId()), customer.name(), customer.email().trim());
            invoice.setEmailTo(customer.email().trim());
            invoice.setEmailStatus(result.sent() ? EmailStatus.SENT : EmailStatus.FAILED);
            invoice.setEmailSentAt(result.sent() ? java.time.Instant.now() : null);
            invoice.setEmailError(result.error());
            if (result.sent()) {
                auditService.record(AuditAction.CUSTOMER_INVOICE_EMAILED, ENTITY, invoice.getId(),
                        Map.of("invoiceNumber", invoice.getInvoiceNumber(), "to", customer.email().trim()));
            }
        }
        invoices.save(invoice);
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public InvoiceView cancel(UUID invoiceId) {
        UUID company = requireCompany();
        CustomerInvoice invoice = load(invoiceId, company);
        if (invoice.isCancelled()) {
            return view(company, invoice);
        }
        invoice.cancel();
        String number = invoice.getInvoiceNumber();
        if (invoice.getSeriesNo() != null) {
            // The next final invoice takes this number again; this one stays on record as "... (cancelled)".
            byte[] c = TimeOrderedUuid.toBytes(company);
            int nth = 1;
            while (invoices.countNumber(c, InvoiceTax.cancelledNumber(number, nth)) > 0) {
                nth++;
            }
            invoice.releaseNumber(InvoiceTax.cancelledNumber(number, nth));
        }
        invoices.save(invoice);
        UUID actor = SecurityUtils.getCurrentUserId().orElse(null);
        // Free the shipments: a cancelled invoice's lines no longer count as "billed".
        for (CustomerInvoiceLine line : lines.findByInvoice(company, invoice.getId())) {
            line.softDelete(actor);
            lines.save(line);
        }
        log.warn("Invoice {} cancelled in company {} by {}", number, company, actor());
        auditService.record(AuditAction.CUSTOMER_INVOICE_CANCELLED, ENTITY, invoice.getId(),
                Map.of("invoiceNumber", number));
        return new InvoiceView(invoice, invoice.balance(), customerInfo(company, invoice.getCustomerId()), List.of(),
                payments.findByInvoice(company, invoice.getId()));
    }

    // ------------------------------------------------------------------ helpers

    private InvoiceView view(UUID company, CustomerInvoice invoice) {
        String suggestion = null;
        if (invoice.isProforma()) {
            suggestion = invoice.getPlannedInvoiceNumber() != null ? invoice.getPlannedInvoiceNumber()
                    : InvoiceTax.finalNumber(InvoiceTax.financialYear(invoice.getInvoiceDate()), invoice.getInvoiceDate(),
                            nextSeriesNo(company, InvoiceTax.financialYear(invoice.getInvoiceDate()), InvoiceTax.month(invoice.getInvoiceDate())));
        }
        return new InvoiceView(invoice, invoice.balance(), customerInfo(company, invoice.getCustomerId()),
                withOrigins(company, lines.findByInvoice(company, invoice.getId())), payments.findByInvoice(company, invoice.getId()),
                issuer(company), suggestion);
    }

    /**
     * Gives every line the city it was picked up from: the pickup pincode's. The booking's own {@code from_city} is the booking
     * branch's city (a Mumbai pickup booked in Pune says Pune), so it only stands in for a pincode that is not in the masters.
     */
    @SuppressWarnings("unchecked")
    private List<CustomerInvoiceLine> withOrigins(UUID company, List<CustomerInvoiceLine> on) {
        if (on.isEmpty()) {
            return on;
        }
        List<Object[]> rows = em.createNativeQuery("SELECT s.id, s.pickup_pincode, s.from_city FROM shipments s "
                        + "WHERE s.company_id = :c AND s.id IN (:shipments)")
                .setParameter("c", TimeOrderedUuid.toBytes(company))
                .setParameter("shipments", on.stream().map(l -> TimeOrderedUuid.toBytes(l.getShipmentId())).toList()).getResultList();
        Map<String, String> cities = new java.util.HashMap<>();
        Map<UUID, String> origins = new java.util.HashMap<>();
        for (Object[] r : rows) {
            String city = cities.computeIfAbsent(r[1] == null ? "" : r[1].toString().trim(), this::cityOf);
            origins.put(TimeOrderedUuid.fromBytes((byte[]) r[0]), !city.isEmpty() ? city : r[2] == null ? null : afterComma(r[2].toString()));
        }
        on.forEach(l -> l.setOriginCity(origins.get(l.getShipmentId())));
        return on;
    }

    /** The pincode's city, "" when it is not known. */
    private String cityOf(String pincode) {
        return pincodes == null || pincode.isEmpty() ? ""
                : pincodes.findByPincode(pincode).map(c -> afterComma(c.cityName())).orElse("");
    }

    private static String afterComma(String place) {
        return place.substring(place.lastIndexOf(',') + 1).trim();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public Issuer issuer() {
        return issuer(requireCompany());
    }

    /**
     * The company as its bills print it: profile (address, GSTIN, PAN, state) plus the invoice settings. The name is the one in
     * Company Settings, which the company admin keeps; while that is still the profile's short name, the profile's legal name.
     */
    @SuppressWarnings("unchecked")
    private Issuer issuer(UUID company) {
        List<Object[]> rows = em.createNativeQuery("SELECT COALESCE(NULLIF(NULLIF(TRIM(cs.company_name), ''), c.company_name), NULLIF(TRIM(c.legal_name), ''), c.company_name), "
                        + "CONCAT_WS(', ', NULLIF(TRIM(c.address_line1), ''), NULLIF(TRIM(c.address_line2), ''), NULLIF(TRIM(c.city), ''), "
                        + "  CONCAT_WS(' - ', NULLIF(TRIM(c.state), ''), NULLIF(TRIM(c.postal_code), ''))), "
                        + "c.gst_number, c.pan_number, c.state, c.mobile, c.email, c.website, c.logo_data_url FROM companies c "
                        + "LEFT JOIN company_settings_config cs ON cs.company_id = c.company_id WHERE c.company_id = :c")
                .setParameter("c", TimeOrderedUuid.toBytes(company)).getResultList();
        Object[] r = rows.isEmpty() ? new Object[9] : rows.get(0);
        CustomerInvoiceSettings s = settingsRepository.findForCompany(company).orElseGet(CustomerInvoiceSettings::new);
        String gstin = firstSet(s.getGstNumber(), str(r[2]));
        String code = InvoiceTax.stateCode(gstin, str(r[4]));
        String state = str(r[4]) != null ? str(r[4]) : InvoiceTax.stateName(code);
        List<String> terms = s.getTerms() == null ? DEFAULT_TERMS
                : java.util.Arrays.stream(s.getTerms().split("\\R")).map(String::trim).filter(t -> !t.isEmpty()).toList();
        String name = str(r[0]);
        // The invoice's own GSTIN, PAN and contact (Invoice settings) wins over the company profile's, field by field.
        return new Issuer(name, str(r[1]), gstin, firstSet(s.getPanNumber(), str(r[3])), state, code, firstSet(s.getInvoicePhone(), str(r[5])),
                firstSet(s.getInvoiceEmail(), str(r[6])), firstSet(s.getInvoiceWebsite(), str(r[7])),
                s.getMsmeRegNo(), s.getBankAccountNo(), s.getBankIfsc(), s.getBankName(), s.getBankBranch(),
                s.getSacCode() == null ? CustomerInvoiceSettings.DEFAULT_SAC : s.getSacCode(),
                s.getServiceDescription() == null ? CustomerInvoiceSettings.DEFAULT_DESCRIPTION : s.getServiceDescription(),
                terms.stream().map(t -> t.replace("{company}", name == null ? "the company" : name)).toList(),
                s.getStampDataUrl(), str(r[8]));
    }

    private static String firstSet(String preferred, String fallback) {
        return preferred != null && !preferred.isBlank() ? preferred.trim() : fallback;
    }

    /** The standard terms printed when none are set; {company} is the company's name. */
    static final List<String> DEFAULT_TERMS = List.of(
            "In case of any discrepancy in the bill, you shall report the matter to {company} in writing to their billing department within 5 days of receipt of the bill.",
            "All bills should be settled within 7 days from the date of receipt of bills at your end.",
            "Cheques should be drawn in favour of {company}, duly mentioning A/C Payee.",
            "In case of dishonour of cheques, a dishonour charge @ Rs. 500/- per cheque shall be charged.",
            "The company reserves its right to charge interest @ 24% p.a. on all such amounts which are not paid within 7 days from the date of receipt of the bills.");

    private CustomerInvoice load(UUID id, UUID company) {
        return invoices.findByIdWithinCompany(id, company).orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    @SuppressWarnings("unchecked")
    private Map<UUID, String[]> customerNames(UUID company) {
        List<Object[]> rows = em.createNativeQuery("SELECT id, COALESCE(NULLIF(TRIM(company_name), ''), TRIM(CONCAT_WS(' ', first_name, last_name))), "
                + "customer_code, gst_number FROM customers WHERE company_id = :c AND customer_type = 'BUSINESS'")
                .setParameter("c", TimeOrderedUuid.toBytes(company)).getResultList();
        return rows.stream().collect(Collectors.toMap(r -> uuid(r[0]), r -> new String[] {String.valueOf(r[1]), str(r[2]), str(r[3])},
                (a, b) -> a, HashMap::new));
    }

    /** The customer as an invoice and its e-mail print it: in the billing name when one is set. */
    @SuppressWarnings("unchecked")
    private CustomerInfo customerInfo(UUID company, UUID customerId) {
        List<Object[]> rows = em.createNativeQuery("SELECT customer_code, COALESCE(NULLIF(TRIM(billing_name), ''), NULLIF(TRIM(company_name), ''), TRIM(CONCAT_WS(' ', first_name, last_name))), "
                        + "mobile, email, gst_number, CONCAT_WS(', ', billing_address_line1, billing_address_line2, billing_city, billing_state, billing_pincode), billing_state "
                        + "FROM customers WHERE id = :id AND company_id = :c")
                .setParameter("id", TimeOrderedUuid.toBytes(customerId)).setParameter("c", TimeOrderedUuid.toBytes(company)).getResultList();
        if (rows.isEmpty()) {
            return new CustomerInfo(customerId, null, null, null, null, null, null);
        }
        Object[] r = rows.get(0);
        return new CustomerInfo(customerId, str(r[0]), str(r[1]), str(r[2]), str(r[3]), str(r[4]), str(r[5]), str(r[6]));
    }

    private static LocalDate today() { return LocalDate.now(ZoneOffset.UTC); }

    private static String str(Object o) { return o == null ? null : o.toString(); }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private static UUID uuid(Object bytes) {
        ByteBuffer b = ByteBuffer.wrap((byte[]) bytes);
        return new UUID(b.getLong(), b.getLong());
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Invoices belong to a company."));
    }

    private String actor() { return SecurityUtils.getCurrentUserId().map(UUID::toString).orElse("system"); }
}
