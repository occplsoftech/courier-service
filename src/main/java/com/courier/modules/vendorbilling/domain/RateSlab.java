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

/** A weight slab of a SLAB_KG line: from (inclusive) to (exclusive; null = no upper end) at a rate per kg. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "rate_slabs")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class RateSlab extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "line_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID lineId;

    @Column(name = "from_kg", nullable = false)
    private BigDecimal fromKg;

    @Column(name = "to_kg")
    private BigDecimal toKg;

    @Column(name = "rate", nullable = false)
    private BigDecimal rate;
}
