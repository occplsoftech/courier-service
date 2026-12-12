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

/** A partner's monthly bill, built only from priced cost lines and approved notes (V256). */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "partner_statements")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class PartnerStatement extends CompanyOwnedEntity {

    @Column(name = "statement_no", nullable = false, updatable = false, length = 30)
    private String statementNo;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "partner_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID partnerId;

    @Column(name = "period", nullable = false, updatable = false, length = 7)
    private String period;

    @Column(name = "period_from", nullable = false, updatable = false)
    private LocalDate periodFrom;

    @Column(name = "period_to", nullable = false, updatable = false)
    private LocalDate periodTo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private StatementStatus status = StatementStatus.DRAFT;

    @Column(name = "line_count", nullable = false)
    private int lineCount;

    @Column(name = "lines_taxable", nullable = false, precision = 12, scale = 2)
    private BigDecimal linesTaxable = BigDecimal.ZERO;

    @Column(name = "notes_taxable", nullable = false, precision = 12, scale = 2)
    private BigDecimal notesTaxable = BigDecimal.ZERO;

    /** The partner's share of to-pay and COD amounts it collected on lines on this statement (earned, taxed like the line). */
    @Column(name = "shares_taxable", nullable = false, precision = 12, scale = 2)
    private BigDecimal sharesTaxable = BigDecimal.ZERO;

    @Column(name = "taxable", nullable = false, precision = 12, scale = 2)
    private BigDecimal taxable = BigDecimal.ZERO;

    @Column(name = "forward_gst", nullable = false, precision = 12, scale = 2)
    private BigDecimal forwardGst = BigDecimal.ZERO;

    @Column(name = "rcm_gst", nullable = false, precision = 12, scale = 2)
    private BigDecimal rcmGst = BigDecimal.ZERO;

    @Column(name = "gst_json", columnDefinition = "TEXT")
    private String gstJson;

    @Column(name = "invoice_value", nullable = false, precision = 12, scale = 2)
    private BigDecimal invoiceValue = BigDecimal.ZERO;

    @Column(name = "tds_section", length = 20)
    private String tdsSection;

    @Column(name = "tds_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal tdsRate = BigDecimal.ZERO;

    @Column(name = "tds_base", nullable = false, precision = 12, scale = 2)
    private BigDecimal tdsBase = BigDecimal.ZERO;

    @Column(name = "tds_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal tdsAmount = BigDecimal.ZERO;

    @Column(name = "tds_working", length = 500)
    private String tdsWorking;

    @Column(name = "collections", nullable = false, precision = 12, scale = 2)
    private BigDecimal collections = BigDecimal.ZERO;

    /** What the partner collected on lines on this statement; for information only, settled through the branch wallet. */
    @Column(name = "collected", nullable = false, precision = 12, scale = 2)
    private BigDecimal collected = BigDecimal.ZERO;

    @Column(name = "brought_forward", nullable = false, precision = 12, scale = 2)
    private BigDecimal broughtForward = BigDecimal.ZERO;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "brought_from_id", columnDefinition = "BINARY(16)")
    private UUID broughtFromId;

    @Column(name = "net", nullable = false, precision = 12, scale = 2)
    private BigDecimal net = BigDecimal.ZERO;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "accepted_by", columnDefinition = "BINARY(16)")
    private UUID acceptedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "remarks", length = 500)
    private String remarks;

    /** Lines and amounts may still change (dispute, withdraw): nothing has been invoiced or approved yet. */
    public boolean isOpenForChanges() {
        return status == StatementStatus.DRAFT || status == StatementStatus.SENT;
    }
}
