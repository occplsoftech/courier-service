package com.courier.modules.vendorbilling.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

/** The partner's GST invoice for a statement, and whether it matches (V256). */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "partner_invoices")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class PartnerInvoice extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "statement_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID statementId;

    @Column(name = "invoice_no", nullable = false, length = 40)
    private String invoiceNo;

    @Column(name = "invoice_date", nullable = false)
    private LocalDate invoiceDate;

    @Column(name = "gstin", length = 15)
    private String gstin;

    @Column(name = "taxable", nullable = false, precision = 12, scale = 2)
    private BigDecimal taxable;

    @Column(name = "gst", nullable = false, precision = 12, scale = 2)
    private BigDecimal gst = BigDecimal.ZERO;

    @Column(name = "matched", nullable = false)
    private boolean matched;

    @Column(name = "mismatch", length = 1000)
    private String mismatch;

    /** Phase 7: the invoice file the partner sent in the portal. */
    @Column(name = "file_url", length = 500)
    private String fileUrl;

    @Column(name = "sent_by_partner", nullable = false)
    private boolean sentByPartner;
}
