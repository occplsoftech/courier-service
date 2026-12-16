package com.courier.modules.customerbilling.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

/** One shipment of a {@link ChargeRecalculationRun}: its amount before and after, or why it was left alone. */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "charge_recalculation_run_lines")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ChargeRecalculationRunLine extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "run_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID runId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    @Column(name = "shipment_number", nullable = false, length = 50)
    private String shipmentNumber;

    @Column(name = "booking_date")
    private LocalDate bookingDate;

    @Column(name = "previous_amount", precision = 19, scale = 2)
    private BigDecimal previousAmount;

    @Column(name = "new_amount", precision = 19, scale = 2)
    private BigDecimal newAmount;

    @Column(name = "outcome", nullable = false, length = 20)
    private String outcome;

    @Column(name = "message", length = 500)
    private String message;

    @Column(name = "invoice_number", length = 40)
    private String invoiceNumber;

    @Column(name = "new_invoice_number", length = 40)
    private String newInvoiceNumber;

    /** The charges before and after: JSON list of {code, label, before, after}; null for older runs. */
    @Column(name = "charge_details", columnDefinition = "TEXT")
    private String chargeDetails;
}
