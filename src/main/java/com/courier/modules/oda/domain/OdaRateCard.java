package com.courier.modules.oda.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * ODA rates of the company ({@code customerId} null) or of one business customer, for every service type
 * ({@code serviceTypeId} null) or one. {@code rates} is an {@link OdaRateTable} as JSON, only with {@link OdaRateMode#TABLE}.
 */
@Entity
@Getter
@NoArgsConstructor
@Table(name = "oda_rate_cards")
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class OdaRateCard extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "customer_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID customerId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "service_type_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID serviceTypeId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "mode", nullable = false, length = 10)
    private OdaRateMode mode;

    @Column(name = "percent", precision = 6, scale = 2)
    private BigDecimal percent;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "rates", columnDefinition = "json")
    private String rates;

    public static OdaRateCard of(UUID customerId, UUID serviceTypeId) {
        OdaRateCard c = new OdaRateCard();
        c.customerId = customerId;
        c.serviceTypeId = serviceTypeId;
        return c;
    }

    /** {@code percent} only with PERCENT, {@code rates} only with TABLE; what does not belong is dropped. */
    public void set(OdaRateMode mode, BigDecimal percent, String rates) {
        this.mode = mode;
        this.percent = mode == OdaRateMode.PERCENT ? percent : null;
        this.rates = mode == OdaRateMode.TABLE ? rates : null;
    }
}
