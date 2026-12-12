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

/** What we owe one partner for one unit of work on one leg; frozen once priced (V255). */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "cost_lines")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CostLine extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "partner_id", columnDefinition = "BINARY(16)")
    private UUID partnerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "partner_role", nullable = false, updatable = false, length = 10)
    private PartnerRole partnerRole;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "vendor_branch_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID vendorBranchId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "co_loader_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID coLoaderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "leg", nullable = false, updatable = false, length = 15)
    private Leg leg;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false, updatable = false, length = 20)
    private CostSourceType sourceType;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "source_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID sourceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "unit_type", nullable = false, updatable = false, length = 10)
    private CostUnitType unitType;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "unit_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID unitId;

    @Column(name = "unit_ref", nullable = false, length = 60)
    private String unitRef;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "segment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID segmentId;

    @Column(name = "attempt", nullable = false)
    private int attempt = 1;

    @Column(name = "event_date", nullable = false)
    private LocalDate eventDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 12)
    private CostLineStatus status;

    @Column(name = "reason", length = 500)
    private String reason;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "card_id", columnDefinition = "BINARY(16)")
    private UUID cardId;

    @Column(name = "card_version")
    private Integer cardVersion;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "rate_line_id", columnDefinition = "BINARY(16)")
    private UUID rateLineId;

    @Column(name = "lane_label", length = 255)
    private String laneLabel;

    @Enumerated(EnumType.STRING)
    @Column(name = "basis", length = 20)
    private RateBasis basis;

    @Column(name = "billed_kg", precision = 10, scale = 3)
    private BigDecimal billedKg;

    @Column(name = "freight", precision = 12, scale = 2)
    private BigDecimal freight;

    @Column(name = "addons_total", precision = 12, scale = 2)
    private BigDecimal addonsTotal;

    @Column(name = "taxable", precision = 12, scale = 2)
    private BigDecimal taxable;

    @Column(name = "boxes")
    private Integer boxes;

    /** Monthly fixed line: LRs of the covered customer(s) in the month. */
    @Column(name = "fixed_lrs")
    private Integer fixedLrs;

    /** Monthly fixed line: days covered in the month. */
    @Column(name = "fixed_days")
    private Integer fixedDays;

    @Enumerated(EnumType.STRING)
    @Column(name = "gst_type", length = 10)
    private GstType gstType;

    @Column(name = "gst_rate", precision = 5, scale = 2)
    private BigDecimal gstRate;

    @Column(name = "gst_amount", precision = 12, scale = 2)
    private BigDecimal gstAmount;

    @Column(name = "addons_json", columnDefinition = "TEXT")
    private String addonsJson;

    @Column(name = "working", columnDefinition = "TEXT")
    private String working;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "statement_id", columnDefinition = "BINARY(16)")
    private UUID statementId;

    @Column(name = "priced_at")
    private Instant pricedAt;

    @Column(name = "reversed_at")
    private Instant reversedAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "reversed_by", columnDefinition = "BINARY(16)")
    private UUID reversedBy;

    /** Not yet on a statement: it may still be reversed (later corrections are notes). */
    public boolean isOpen() {
        return statementId == null && status != CostLineStatus.REVERSED;
    }
}
