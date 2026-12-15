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

/** One "Recalculate charges" run for a business customer (V268): why, the totals, and the invoices it replaced. */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "charge_recalculation_runs")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ChargeRecalculationRun extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "customer_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID customerId;

    @Column(name = "period_from", nullable = false, updatable = false)
    private LocalDate periodFrom;

    @Column(name = "period_to", nullable = false, updatable = false)
    private LocalDate periodTo;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Column(name = "shipments_changed", nullable = false)
    private int shipmentsChanged;

    @Column(name = "shipments_skipped", nullable = false)
    private int shipmentsSkipped;

    @Column(name = "previous_total", nullable = false, precision = 19, scale = 2)
    private BigDecimal previousTotal;

    @Column(name = "new_total", nullable = false, precision = 19, scale = 2)
    private BigDecimal newTotal;

    @Column(name = "cancelled_invoices", length = 1000)
    private String cancelledInvoices;

    @Column(name = "new_invoices", length = 1000)
    private String newInvoices;
}
