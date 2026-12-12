package com.courier.modules.vendorbilling.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

/** Money paid to a partner for a statement, or received from one for a receivable (V256). */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "partner_payments")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class PartnerPayment extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "statement_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID statementId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "partner_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID partnerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "direction", nullable = false, updatable = false, length = 10)
    private PaymentDirection direction;

    @Column(name = "amount", nullable = false, updatable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "paid_on", nullable = false, updatable = false)
    private LocalDate paidOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "mode", nullable = false, updatable = false, length = 10)
    private PaymentMode mode;

    @Column(name = "reference", updatable = false, length = 40)
    private String reference;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "bank_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID bankId;

    @Column(name = "remarks", updatable = false, length = 300)
    private String remarks;
}
