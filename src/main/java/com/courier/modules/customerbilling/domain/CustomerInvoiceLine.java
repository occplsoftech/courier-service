package com.courier.modules.customerbilling.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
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
import java.time.LocalDate;
import java.util.UUID;

/** One shipment on an invoice. A shipment may sit on one live line only. */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "customer_invoice_lines")
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CustomerInvoiceLine extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "invoice_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID invoiceId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    @Column(name = "shipment_number", nullable = false, length = 50)
    private String shipmentNumber;

    @Column(name = "booking_date")
    private LocalDate bookingDate;

    @Column(name = "consignee", length = 150)
    private String consignee;

    @Column(name = "destination_pincode", length = 10)
    private String destinationPincode;

    /** The destination city ("TO" on the invoice) and the mode, e.g. SURFACE or LAPTOP-SURFACE. */
    @Column(name = "destination_city", length = 100)
    private String destinationCity;

    /** The city the shipment was picked up from; read from the booking when the invoice is opened, not stored. */
    @Transient
    private String originCity;

    @Column(name = "mode", length = 60)
    private String mode;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "actual_weight", nullable = false, precision = 12, scale = 3)
    private BigDecimal actualWeight;

    @Column(name = "payment_mode", length = 60)
    private String paymentMode;

    @Column(name = "prepaid", nullable = false)
    private boolean prepaid;

    @Column(name = "gst_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal gstAmount;

    /** Additional charges / expenses added after booking, included in {@link #amount} (no GST). */
    @Column(name = "expense_amount", nullable = false, precision = 14, scale = 2)
    @Builder.Default
    private BigDecimal expenseAmount = BigDecimal.ZERO;

    /** Their reasons, e.g. "Loading ₹200.00; Octroi ₹150.00". */
    @Column(name = "expense_note", length = 500)
    private String expenseNote;

    /** Freight charge before GST (the booking's net amount less its GST); the invoice's taxable value. Null before V272. */
    @Column(name = "taxable_amount", precision = 14, scale = 2)
    private BigDecimal taxableAmount;

    @Column(name = "amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    // ---- the charge breakup as billed (V280); null on lines raised before it. They add up to taxableAmount:
    // otherCharge is whatever of it the named charges do not cover (older bookings' docket/mathadi/packing included).

    @Column(name = "freight_charge", precision = 14, scale = 2)
    private BigDecimal freightCharge;

    @Column(name = "docket_charge", precision = 14, scale = 2)
    private BigDecimal docketCharge;

    @Column(name = "mathadi_charge", precision = 14, scale = 2)
    private BigDecimal mathadiCharge;

    @Column(name = "packing_charge", precision = 14, scale = 2)
    private BigDecimal packingCharge;

    @Column(name = "fuel_charge", precision = 14, scale = 2)
    private BigDecimal fuelCharge;

    /** Risk cover (FOV, the booking's insurance charge). */
    @Column(name = "fov_charge", precision = 14, scale = 2)
    private BigDecimal fovCharge;

    @Column(name = "oda_charge", precision = 14, scale = 2)
    private BigDecimal odaCharge;

    @Column(name = "other_charge", precision = 14, scale = 2)
    private BigDecimal otherCharge;
}
