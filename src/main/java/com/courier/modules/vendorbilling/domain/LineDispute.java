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
import java.util.UUID;

/** A partner's dispute of one cost line; the line leaves its statement until this is resolved (V256). */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "line_disputes")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class LineDispute extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "cost_line_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID costLineId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "partner_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID partnerId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "statement_id", columnDefinition = "BINARY(16)")
    private UUID statementId;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Column(name = "partner_amount", updatable = false, precision = 12, scale = 2)
    private BigDecimal partnerAmount;

    /** Phase 7: a photo or PDF the partner attached in the portal. */
    @Column(name = "evidence_url", length = 500)
    private String evidenceUrl;

    @Column(name = "raised_by_partner", nullable = false)
    private boolean raisedByPartner;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private DisputeStatus status = DisputeStatus.OPEN;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", length = 20)
    private DisputeOutcome outcome;

    @Column(name = "resolution", length = 500)
    private String resolution;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "note_id", columnDefinition = "BINARY(16)")
    private UUID noteId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "open_line_id", columnDefinition = "BINARY(16)")
    private UUID openLineId;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "resolved_by", columnDefinition = "BINARY(16)")
    private UUID resolvedBy;
}
