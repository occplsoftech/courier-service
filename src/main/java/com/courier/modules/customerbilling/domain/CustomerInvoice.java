package com.courier.modules.customerbilling.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.shared.exception.BusinessRuleException;

/**
 * A bill to one business customer for a set of bookings. {@code balance()} is what is still owed:
 * total less what was paid at the counter ({@code prepaidAmount}) and receipts recorded since.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "customer_invoices")
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CustomerInvoice extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "customer_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID customerId;

    /** The proforma's PF number until "Create invoice"; then the final tax invoice number (e.g. 2026-27/DEC/105). */
    @Column(name = "invoice_number", nullable = false, length = 40)
    private String invoiceNumber;

    /** The number it had as a proforma (PF/2026-27/0001). Invoices raised before V272 carry their old number here. */
    @Column(name = "proforma_number", length = 40)
    private String proformaNumber;

    /** Financial year (2026-27), month (JAN) and running number of a final invoice in the series; null on a proforma.
     *  The running number starts again every month (V310). */
    @Column(name = "series_fy", length = 7)
    private String seriesFy;

    @Column(name = "series_month", length = 3)
    private String seriesMonth;

    @Column(name = "series_no")
    private Integer seriesNo;

    @Column(name = "finalized_at")
    private Instant finalizedAt;

    /** GST worked out on the invoice (V272). Null on invoices raised before, whose totals are the sum of the bookings. */
    @Column(name = "taxable_amount", precision = 14, scale = 2)
    private BigDecimal taxableAmount;

    /** Additional charges added after booking: billed as entered, without GST. */
    @Column(name = "expense_amount", precision = 14, scale = 2)
    private BigDecimal expenseAmount;

    @Column(name = "gst_percent", precision = 5, scale = 2)
    private BigDecimal gstPercent;

    @Column(name = "cgst_amount", precision = 14, scale = 2)
    private BigDecimal cgstAmount;

    @Column(name = "sgst_amount", precision = 14, scale = 2)
    private BigDecimal sgstAmount;

    @Column(name = "igst_amount", precision = 14, scale = 2)
    private BigDecimal igstAmount;

    @Column(name = "round_off", precision = 14, scale = 2)
    private BigDecimal roundOff;

    /** Place of supply: the customer's state and its GST state code. */
    @Column(name = "supply_state", length = 60)
    private String supplyState;

    @Column(name = "supply_state_code", length = 2)
    private String supplyStateCode;

    @Column(name = "po_number", length = 50)
    private String poNumber;

    @Column(name = "po_date")
    private LocalDate poDate;

    @Column(name = "vendor_code", length = 50)
    private String vendorCode;

    /** e-Invoice details from the GST portal, typed on the proforma: invoice reference number, acknowledgement no. and date. */
    @Column(name = "irn", length = 64)
    private String irn;

    @Column(name = "ack_no", length = 30)
    private String ackNo;

    @Column(name = "ack_date")
    private LocalDate ackDate;

    /** The signed QR text the e-invoice portal gave with the IRN, kept exactly: the printed QR code carries it. */
    @Column(name = "signed_qr", columnDefinition = "TEXT")
    private String signedQr;

    /** The final number chosen on the proforma's Edit; used, if still free, when the final invoice is created. */
    @Column(name = "planned_invoice_number", length = 40)
    private String plannedInvoiceNumber;

    @Column(name = "credit_days", nullable = false)
    @Builder.Default
    private int creditDays = 0;

    @Column(name = "invoice_date", nullable = false)
    private LocalDate invoiceDate;

    @Column(name = "period_from", nullable = false)
    private LocalDate periodFrom;

    @Column(name = "period_to", nullable = false)
    private LocalDate periodTo;

    @Enumerated(EnumType.STRING)
    @Column(name = "billing_frequency", nullable = false, length = 15)
    private BillingFrequency billingFrequency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private InvoiceStatus status = InvoiceStatus.UNPAID;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 10)
    private InvoiceSource source;

    @Enumerated(EnumType.STRING)
    @Column(name = "approval_status", nullable = false, length = 20)
    @Builder.Default
    private ApprovalStatus approvalStatus = ApprovalStatus.PENDING_APPROVAL;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "approved_by", columnDefinition = "BINARY(16)")
    private UUID approvedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "email_status", nullable = false, length = 20)
    @Builder.Default
    private EmailStatus emailStatus = EmailStatus.NOT_SENT;

    @Column(name = "email_to", length = 255)
    private String emailTo;

    @Column(name = "email_sent_at")
    private Instant emailSentAt;

    @Column(name = "email_error", length = 255)
    private String emailError;

    @Column(name = "shipments_count", nullable = false)
    private int shipmentsCount;

    @Column(name = "total_quantity", nullable = false)
    private int totalQuantity;

    @Column(name = "total_weight", nullable = false, precision = 14, scale = 3)
    @Builder.Default
    private BigDecimal totalWeight = BigDecimal.ZERO;

    @Column(name = "gst_amount", nullable = false, precision = 14, scale = 2)
    @Builder.Default
    private BigDecimal gstAmount = BigDecimal.ZERO;

    @Column(name = "total_amount", nullable = false, precision = 14, scale = 2)
    @Builder.Default
    private BigDecimal totalAmount = BigDecimal.ZERO;

    @Column(name = "prepaid_amount", nullable = false, precision = 14, scale = 2)
    @Builder.Default
    private BigDecimal prepaidAmount = BigDecimal.ZERO;

    @Column(name = "amount_paid", nullable = false, precision = 14, scale = 2)
    @Builder.Default
    private BigDecimal amountPaid = BigDecimal.ZERO;

    @Column(name = "remarks", length = 255)
    private String remarks;

    public BigDecimal balance() {
        return totalAmount.subtract(prepaidAmount).subtract(amountPaid).max(BigDecimal.ZERO);
    }

    /** Due date: invoice date plus the credit period. */
    public LocalDate dueDate() {
        return invoiceDate == null ? null : invoiceDate.plusDays(Math.max(0, creditDays));
    }

    /** A proforma: generated, not yet turned into the final tax invoice. Its lines and totals can still change. */
    public boolean isProforma() {
        return !isApproved() && !isCancelled();
    }

    public void requireProforma() {
        if (!isProforma()) {
            throw new BusinessRuleException(isCancelled() ? "This invoice is cancelled."
                    : "This is a final invoice and cannot be edited.");
        }
    }

    public boolean isApproved() {
        return approvalStatus == ApprovalStatus.APPROVED;
    }

    /** Approves a pending invoice. Idempotent for an already-approved one is the caller's check. */
    public void approve(UUID actor) {
        if (isCancelled()) {
            throw new BusinessRuleException("A cancelled invoice cannot be approved.");
        }
        this.approvalStatus = ApprovalStatus.APPROVED;
        this.approvedAt = Instant.now();
        this.approvedBy = actor;
    }

    public void requireApproved() {
        if (!isApproved()) {
            throw new BusinessRuleException("Approve this invoice before recording payments against it.");
        }
    }

    public boolean isCancelled() {
        return status == InvoiceStatus.CANCELLED;
    }

    /** Adds a receipt and moves the status to PARTLY_PAID / PAID. */
    public void applyPayment(BigDecimal amount) {
        if (isCancelled()) {
            throw new BusinessRuleException("A cancelled invoice cannot take a payment.");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new BusinessRuleException("Payment amount must be greater than zero.");
        }
        if (amount.compareTo(balance()) > 0) {
            throw new BusinessRuleException("Payment %s is more than the outstanding balance %s."
                    .formatted(amount.toPlainString(), balance().toPlainString()));
        }
        this.amountPaid = amountPaid.add(amount);
        refreshStatus();
    }

    /** Undoes a receipt: its amount goes back on the balance and the status follows. */
    public void reversePayment(BigDecimal amount) {
        if (isCancelled()) {
            throw new BusinessRuleException("A cancelled invoice has no payments to reverse.");
        }
        this.amountPaid = amountPaid.subtract(amount).max(BigDecimal.ZERO);
        refreshStatus();
    }

    public void refreshStatus() {
        if (isCancelled()) {
            return;
        }
        this.status = balance().signum() == 0 ? InvoiceStatus.PAID
                : (amountPaid.signum() > 0 ? InvoiceStatus.PARTLY_PAID : InvoiceStatus.UNPAID);
    }

    public void cancel() {
        if (amountPaid.signum() > 0) {
            throw new BusinessRuleException("This invoice has payments recorded and cannot be cancelled.");
        }
        this.status = InvoiceStatus.CANCELLED;
    }

    /** Gives a cancelled final invoice's number back to the series: it is kept here marked, as {@code 2026-27/DEC/001 (cancelled)}. */
    public void releaseNumber(String marked) {
        this.invoiceNumber = marked;
        this.seriesFy = null;
        this.seriesMonth = null;
        this.seriesNo = null;
    }
}
