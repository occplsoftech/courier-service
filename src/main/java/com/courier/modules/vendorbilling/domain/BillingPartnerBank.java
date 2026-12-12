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

import java.time.Instant;
import java.util.UUID;

/** A payout bank account of a billing partner. Never edited: a change is a new account that needs approval. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "billing_partner_banks")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class BillingPartnerBank extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "partner_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID partnerId;

    @Column(name = "account_holder", nullable = false, length = 150, updatable = false)
    private String accountHolder;

    @Column(name = "account_number", nullable = false, length = 34, updatable = false)
    private String accountNumber;

    @Column(name = "ifsc", nullable = false, length = 11, updatable = false)
    private String ifsc;

    @Column(name = "bank_name", length = 150, updatable = false)
    private String bankName;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private PartnerBankStatus status = PartnerBankStatus.PENDING;

    @Column(name = "decided_at")
    private Instant decidedAt;

    /** The account number with all but the last four digits hidden. */
    public String maskedNumber() {
        String n = accountNumber == null ? "" : accountNumber;
        return n.length() <= 4 ? n : "X".repeat(n.length() - 4) + n.substring(n.length() - 4);
    }
}
