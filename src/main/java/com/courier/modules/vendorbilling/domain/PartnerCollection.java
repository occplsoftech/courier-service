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

/**
 * One to-pay or COD amount collected by the partner who delivered the shipment, and the partner's agreed share of it
 * (V257). The share is the partner's earning, billed on the statement that bills the delivery line; the amount itself is
 * settled through the branch wallet, so a statement shows it but does not deduct it.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "partner_collections")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class PartnerCollection extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "partner_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID partnerId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "cost_line_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID costLineId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    @Column(name = "shipment_ref", nullable = false, updatable = false, length = 60)
    private String shipmentRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "component", nullable = false, updatable = false, length = 20)
    private CollectionComponent component;

    @Column(name = "amount", nullable = false, updatable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "share_pct", nullable = false, updatable = false, precision = 5, scale = 2)
    private BigDecimal sharePct;

    @Column(name = "share_amount", nullable = false, updatable = false, precision = 12, scale = 2)
    private BigDecimal shareAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "gst_type", nullable = false, updatable = false, length = 10)
    private GstType gstType;

    @Column(name = "gst_rate", nullable = false, updatable = false, precision = 5, scale = 2)
    private BigDecimal gstRate = BigDecimal.ZERO;

    @Column(name = "event_date", nullable = false, updatable = false)
    private LocalDate eventDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private CollectionStatus status = CollectionStatus.ACTIVE;
}
