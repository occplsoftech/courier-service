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

/** A billing partner's rate card for one role, versioned. Only an approved card prices parcels, and an approved card is never edited. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "rate_cards")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class RateCard extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "partner_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID partnerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "partner_role", nullable = false, updatable = false, length = 10)
    private PartnerRole partnerRole;

    @Column(name = "card_version", nullable = false, updatable = false)
    private int cardVersion;

    @Column(name = "valid_from", nullable = false)
    private LocalDate validFrom;

    @Column(name = "valid_to")
    private LocalDate validTo;

    @Enumerated(EnumType.STRING)
    @Column(name = "billing_unit", nullable = false, length = 12)
    private BillingUnit billingUnit = BillingUnit.SHIPMENT_LR;

    @Enumerated(EnumType.STRING)
    @Column(name = "weight_type", nullable = false, length = 10)
    private WeightType weightType = WeightType.CHARGEABLE;

    @Column(name = "volumetric_divisor")
    private BigDecimal volumetricDivisor;

    @Column(name = "cft_factor")
    private BigDecimal cftFactor;

    @Enumerated(EnumType.STRING)
    @Column(name = "compare_level", nullable = false, length = 5)
    private CompareLevel compareLevel = CompareLevel.PIECE;

    @Column(name = "rounding_step", nullable = false)
    private BigDecimal roundingStep = BigDecimal.ONE;

    @Enumerated(EnumType.STRING)
    @Column(name = "gst_type", nullable = false, length = 10)
    private GstType gstType = GstType.NONE;

    @Column(name = "gst_rate", nullable = false)
    private BigDecimal gstRate = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private RateCardStatus status = RateCardStatus.DRAFT;

    @Column(name = "source", nullable = false, length = 20)
    private String source = "MANUAL";

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "previous_card_id", columnDefinition = "BINARY(16)")
    private UUID previousCardId;

    @Column(name = "notes", length = 500)
    private String notes;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "submitted_by", columnDefinition = "BINARY(16)")
    private UUID submittedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "approved_by", columnDefinition = "BINARY(16)")
    private UUID approvedBy;

    public boolean isEditable() {
        return status == RateCardStatus.DRAFT;
    }

    /** Covers {@code date} by its validity window (whatever its status). */
    public boolean covers(LocalDate date) {
        return !date.isBefore(validFrom) && (validTo == null || !date.isAfter(validTo));
    }
}
