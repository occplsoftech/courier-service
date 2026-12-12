package com.courier.modules.vendorbilling.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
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

/** A business customer ticked on a MONTHLY_FIXED rate line, with its own amount (per-customer mode) and dates. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "rate_fixed_customers")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class RateFixedCustomer extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "card_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID cardId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "line_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID lineId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "customer_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID customerId;

    @Column(name = "monthly_amount")
    private BigDecimal monthlyAmount;

    @Column(name = "covered_from", nullable = false)
    private LocalDate coveredFrom;

    @Column(name = "covered_to")
    private LocalDate coveredTo;

    @Column(name = "prorate", nullable = false)
    private boolean prorate = true;

    @Column(name = "lr_cap")
    private Integer lrCap;

    @Column(name = "over_cap_rate")
    private BigDecimal overCapRate;

    /** Covered on {@code d}. */
    public boolean covers(LocalDate d) {
        return !d.isBefore(coveredFrom) && (coveredTo == null || !d.isAfter(coveredTo));
    }
}
