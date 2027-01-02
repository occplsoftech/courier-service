package com.courier.modules.customerbilling.api;

import com.courier.modules.customerbilling.domain.ApprovalStatus;
import com.courier.modules.customerbilling.domain.EmailStatus;
import com.courier.modules.customerbilling.domain.InvoiceSource;
import com.courier.modules.customerbilling.domain.InvoiceStatus;
import com.courier.modules.customerbilling.domain.PaymentMethod;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Wire contract of {@code /api/v1/customer-invoices}. */
public final class CustomerBillingDtos {

    private CustomerBillingDtos() {
    }

    /** {@code from} (optional) = first booking day billed; {@code asOf} = last booking day billed (default today). */
    public record GenerateRequest(@NotNull UUID customerId, LocalDate asOf, LocalDate from,
                                  /** Only these shipments; absent = everything unbilled in the period. */
                                  java.util.Set<UUID> shipmentIds) {
        public GenerateRequest(UUID customerId, LocalDate asOf) {
            this(customerId, asOf, null, null);
        }
    }

    public record PaymentRequest(
            @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal amount,
            LocalDate paidOn,
            @NotNull PaymentMethod method,
            @Size(max = 100) String reference,
            @Size(max = 255) String remarks,
            @Size(max = 500) String proofUrl,
            @Size(max = 255) String proofName) {
    }

    /** Change status to PAID: the whole outstanding balance is received. */
    public record MarkPaidRequest(
            LocalDate paidOn,
            @NotNull PaymentMethod method,
            @Size(max = 100) String reference,
            @Size(max = 255) String remarks,
            @Size(max = 500) String proofUrl,
            @Size(max = 255) String proofName) {
    }

    public record ProofRequest(@NotNull @Size(max = 500) String proofUrl, @Size(max = 255) String proofName) {
    }

    public record UploadProofResponse(String url, String name) {
    }

    /**
     * One invoice in a list or report. {@code proforma} = not yet a final tax invoice; {@code invoiceNumber} is then the
     * PF number. Tax amounts are null on invoices raised before the GST split (V272).
     */
    public record InvoiceSummaryResponse(
            UUID id, String invoiceNumber, UUID customerId, String customerName, LocalDate invoiceDate,
            LocalDate periodFrom, LocalDate periodTo, InvoiceStatus status, ApprovalStatus approvalStatus, EmailStatus emailStatus,
            InvoiceSource source, int shipmentsCount, int totalQuantity, BigDecimal totalWeight, BigDecimal totalAmount,
            BigDecimal prepaidAmount, BigDecimal amountPaid, BigDecimal balance,
            boolean proforma, String proformaNumber, String plannedInvoiceNumber, String customerCode, String customerGstNumber,
            String supplyState, BigDecimal taxableAmount, BigDecimal expenseAmount, BigDecimal cgstAmount, BigDecimal sgstAmount,
            BigDecimal igstAmount, BigDecimal gstAmount, BigDecimal roundOff, LocalDate dueDate, Instant finalizedAt) {
    }

    public record CustomerInfoResponse(UUID id, String code, String name, String mobile, String email,
                                       String gstNumber, String billingAddress, String billingState) {
    }

    /** {@code originCity} = the pickup pincode's city. {@code taxableAmount} = freight charge before GST (the invoice's "Freight Ch."); {@code amount} = with booking GST and expenses. */
    public record LineResponse(UUID id, UUID shipmentId, String shipmentNumber, LocalDate bookingDate, String consignee,
                               String destinationPincode, int quantity, BigDecimal actualWeight, String paymentMode,
                               boolean prepaid, BigDecimal gstAmount, BigDecimal expenseAmount, String expenseNote,
                               BigDecimal amount, String destinationCity, String mode, BigDecimal taxableAmount,
                               ChargeBreakup charges, String originCity) {
    }

    /**
     * A line's charges in the invoice's columns (V280); null on lines raised before it. They add up to
     * {@code taxableAmount}: {@code other} is what the named charges leave over (an older booking's docket / mathadi /
     * packing included, when it did not keep them apart).
     */
    public record ChargeBreakup(BigDecimal freight, BigDecimal docket, BigDecimal mathadi, BigDecimal packing,
                                BigDecimal fuel, BigDecimal fov, BigDecimal oda, BigDecimal other) {
    }

    /** GST worked out on the invoice: CGST + SGST (same state) or IGST. Null amounts on invoices raised before V272. */
    public record TaxResponse(BigDecimal taxableAmount, BigDecimal expenseAmount, BigDecimal gstPercent, boolean intraState,
                              BigDecimal cgstAmount, BigDecimal sgstAmount, BigDecimal igstAmount, BigDecimal gstAmount,
                              BigDecimal roundOff, BigDecimal grandTotal, String supplyState, String supplyStateCode) {
    }

    /** The company as the tax invoice prints it. */
    public record IssuerResponse(String name, String address, String gstNumber, String panNumber, String state, String stateCode,
                                 String phone, String email, String website, String msmeRegNo, String bankAccountNo,
                                 String bankIfsc, String bankName, String bankBranch, String sacCode, String serviceDescription,
                                 List<String> terms, String stampDataUrl) {
    }

    /** Edit a proforma. {@code invoiceNumber} = the final number it will take (blank = the next in the series). */
    /**
     * IS015: a proforma line's booking as it is to be. Null leaves a field (or a charge column) as booked. {@code weight}
     * is the actual weight in kg; {@code reason} is needed when a charge changes.
     */
    public record LineBookingEditRequest(@Size(max = 255) String consignee, @Size(max = 6) String deliveryPincode,
                                         @DecimalMin(value = "0.001") BigDecimal weight, Integer pieces,
                                         ChargeBreakup charges, @Size(max = 200) String reason) {
    }

    public record ProformaRequest(@Size(max = 40) String invoiceNumber, LocalDate invoiceDate, @Size(max = 50) String poNumber,
                                  LocalDate poDate, @Size(max = 50) String vendorCode, Integer creditDays,
                                  @Size(max = 255) String remarks,
                                  @Pattern(regexp = "^\\s*(?:[0-9A-Za-z]\\s*){0,64}$",
                                          message = "The IRN can have letters and numbers only, at most 64") String irn,
                                  @Size(max = 30, message = "The Ack No. can have at most 30 characters") String ackNo,
                                  LocalDate ackDate,
                                  @Size(max = 2900, message = "The QR code text is too long")
                                  @Pattern(regexp = "^\\s*$|^\\s*[0-9A-Za-z_-]+\\.[0-9A-Za-z_-]+\\.[0-9A-Za-z_-]+\\s*$",
                                          message = "This is not the signed QR code of the e-invoice portal") String signedQr) {
    }

    public record NextNumberResponse(String invoiceNumber) {
    }

    /** Tax invoice settings. {@code nextInvoiceNumber} is read-only: what the next final invoice would be numbered today. */
    public record InvoiceSettingsDto(int nextInvoiceNo, String nextInvoiceFy, int defaultCreditDays, @Size(max = 50) String msmeRegNo,
                                     @Size(max = 40) String bankAccountNo, @Size(max = 20) String bankIfsc,
                                     @Size(max = 100) String bankName, @Size(max = 150) String bankBranch,
                                     @Size(max = 10) String sacCode, @Size(max = 100) String serviceDescription,
                                     @Size(max = 4000) String terms, String nextInvoiceNumber,
                                     @Size(max = 30) String invoicePhone, @Size(max = 150) String invoiceEmail,
                                     @Size(max = 150) String invoiceWebsite,
                                     /** Read-only here: set through PUT / DELETE /settings/stamp. */
                                     String stampDataUrl,
                                     /** Blank = the company profile's PAN. */
                                     @Pattern(regexp = "^\\s*$|^\\s*[A-Za-z]{5}[0-9]{4}[A-Za-z]\\s*$",
                                             message = "PAN must be 10 characters, like AAAAA0000A") String panNumber,
                                     /** Blank = the company profile's GSTIN. */
                                     @Pattern(regexp = "^\\s*$|^\\s*[0-9]{2}[A-Za-z]{5}[0-9]{4}[A-Za-z][1-9A-Za-z][Zz][0-9A-Za-z]\\s*$",
                                             message = "GST no. must be 15 characters, like 27AAAAA0000A1Z5") String gstNumber) {
        public InvoiceSettingsDto(int nextInvoiceNo, String nextInvoiceFy, int defaultCreditDays, String msmeRegNo,
                                  String bankAccountNo, String bankIfsc, String bankName, String bankBranch, String sacCode,
                                  String serviceDescription, String terms, String nextInvoiceNumber) {
            this(nextInvoiceNo, nextInvoiceFy, defaultCreditDays, msmeRegNo, bankAccountNo, bankIfsc, bankName, bankBranch,
                    sacCode, serviceDescription, terms, nextInvoiceNumber, null, null, null, null, null, null);
        }
    }

    public record PaymentResponse(UUID id, BigDecimal amount, LocalDate paidOn, PaymentMethod method,
                                  String reference, String remarks, String proofName, String proofLink,
                                  Instant createdDate) {
    }

    public record InvoiceResponse(
            UUID id, String invoiceNumber, LocalDate invoiceDate, LocalDate periodFrom, LocalDate periodTo,
            InvoiceStatus status, ApprovalStatus approvalStatus, Instant approvedAt, EmailStatus emailStatus, String emailTo,
            Instant emailSentAt, String emailError, InvoiceSource source, String billingFrequency, int shipmentsCount, int totalQuantity,
            BigDecimal totalWeight, BigDecimal gstAmount, BigDecimal totalAmount, BigDecimal prepaidAmount,
            BigDecimal amountPaid, BigDecimal balance, CustomerInfoResponse customer,
            List<LineResponse> lines, List<PaymentResponse> payments, Instant createdDate, Long version,
            /** Why it was cancelled and what replaced it, or what it replaces (charge recalculation). */
            String remarks,
            boolean proforma, String proformaNumber, String plannedInvoiceNumber, String suggestedInvoiceNumber,
            String seriesFy, Integer seriesNo, Instant finalizedAt, String poNumber, LocalDate poDate, String vendorCode,
            int creditDays, LocalDate dueDate, TaxResponse tax, IssuerResponse issuer,
            /** e-Invoice details entered on the proforma; {@code signedQr} is the text of the QR code to print. */
            String irn, String ackNo, LocalDate ackDate, String signedQr) {
    }

    public record UnbilledResponse(UUID customerId, int shipments, int quantity, BigDecimal weight,
                                   BigDecimal amount, BigDecimal prepaid, int olderUnbilled, int ratePending) {
    }

    public record CycleResult(int invoicesIssued) {
    }
}
