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

import java.util.UUID;

/** One box a cost line pays for, with its billed kg and its share of the amount (V255). */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "cost_line_boxes")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CostLineBox extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "cost_line_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID costLineId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "box_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID boxId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "leg", nullable = false, updatable = false, length = 15)
    private Leg leg;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "segment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID segmentId;

    @Column(name = "attempt", nullable = false)
    private int attempt = 1;

    @Column(name = "billed_kg", precision = 10, scale = 3)
    private BigDecimal billedKg;

    @Column(name = "amount", precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "live")
    private Integer live;
}
