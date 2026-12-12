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
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** An add-on of a rate card; leg null = every leg except FREE lines. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "rate_addons")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class RateAddon extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "card_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID cardId;

    @Enumerated(EnumType.STRING)
    @Column(name = "leg", length = 15)
    private Leg leg;

    @Enumerated(EnumType.STRING)
    @Column(name = "code", nullable = false, length = 15)
    private AddonCode code;

    @Enumerated(EnumType.STRING)
    @Column(name = "calc", nullable = false, length = 15)
    private AddonCalc calc;

    @Column(name = "value", nullable = false)
    private BigDecimal value;

    @Column(name = "min_value")
    private BigDecimal minValue;
}
