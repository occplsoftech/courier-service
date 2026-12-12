package com.courier.modules.approval.domain;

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

import java.util.UUID;

/** One step's decision on a request. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "approval_decisions")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ApprovalDecision extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "request_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID requestId;

    @Column(name = "step_no", nullable = false, updatable = false)
    private int stepNo;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "decider_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID deciderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision", nullable = false, length = 10, updatable = false)
    private ApprovalDecisionType decision;

    @Column(name = "comment", length = 500, updatable = false)
    private String comment;
}
