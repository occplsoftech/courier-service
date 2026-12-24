package com.courier.modules.cashbill.domain;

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
import java.time.LocalDate;
import java.util.UUID;

/**
 * The GST bill of one or more cash (Paid) bookings without a business customer, with the figures it was issued with (V288).
 * Its shipments are {@link CashBillShipment} (V294); {@link #shipmentId} and {@link #shipmentNumber} are the first one's.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "cash_bills")
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CashBill extends CompanyOwnedEntity {

    public enum Status { ISSUED, CANCELLED }

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    @Column(name = "shipment_number", nullable = false, length = 50)
    private String shipmentNumber;

    @Column(name = "bill_number", nullable = false, updatable = false, length = 20)
    private String billNumber;

    @Column(name = "series_fy", nullable = false, updatable = false, length = 7)
    private String seriesFy;

    @Column(name = "series_no", nullable = false, updatable = false)
    private int seriesNo;

    @Column(name = "bill_date", nullable = false)
    private LocalDate billDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status;

    @Column(name = "cancel_reason", length = 255)
    private String cancelReason;

    @Column(name = "customer_name", nullable = false, length = 150)
    private String customerName;

    @Column(name = "customer_address", length = 500)
    private String customerAddress;

    @Column(name = "customer_mobile", length = 20)
    private String customerMobile;

    @Column(name = "customer_gstin", length = 15)
    private String customerGstin;

    @Column(name = "supply_state_code", length = 2)
    private String supplyStateCode;

    @Column(name = "supply_state", length = 60)
    private String supplyState;

    /** JSON list of {@code {label, amount}}; adds up to {@link #taxableAmount}. */
    @Column(name = "charge_lines", nullable = false, columnDefinition = "TEXT")
    private String chargeLines;

    @Column(name = "taxable_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal taxableAmount;

    @Column(name = "non_taxable_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal nonTaxableAmount;

    @Column(name = "gst_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal gstPercent;

    @Column(name = "cgst_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal cgstAmount;

    @Column(name = "sgst_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal sgstAmount;

    @Column(name = "igst_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal igstAmount;

    @Column(name = "round_off", nullable = false, precision = 14, scale = 2)
    private BigDecimal roundOff;

    @Column(name = "total_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal totalAmount;
}
