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

/** A credit or debit note to a partner: every correction to its pay, approved before it is billed (V256). */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "adjustment_notes")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class AdjustmentNote extends CompanyOwnedEntity {

    @Column(name = "note_no", nullable = false, updatable = false, length = 30)
    private String noteNo;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "partner_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID partnerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "partner_role", nullable = false, updatable = false, length = 10)
    private PartnerRole partnerRole;

    @Enumerated(EnumType.STRING)
    @Column(name = "note_type", nullable = false, updatable = false, length = 10)
    private NoteType noteType;

    @Column(name = "amount", nullable = false, updatable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "gst_type", nullable = false, updatable = false, length = 10)
    private GstType gstType;

    @Column(name = "gst_rate", nullable = false, updatable = false, precision = 5, scale = 2)
    private BigDecimal gstRate = BigDecimal.ZERO;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "cost_line_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID costLineId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "dispute_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID disputeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private NoteStatus status = NoteStatus.PENDING_APPROVAL;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "statement_id", columnDefinition = "BINARY(16)")
    private UUID statementId;

    /** The note's effect on taxable: + for a credit, − for a debit. */
    public BigDecimal signedAmount() {
        return noteType == NoteType.CREDIT ? amount : amount.negate();
    }
}
