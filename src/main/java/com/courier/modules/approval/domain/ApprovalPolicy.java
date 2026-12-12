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
import org.hibernate.annotations.SQLRestriction;

/** Who approves one subject type in a company: the ordered steps, each a role code. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "approval_policies")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ApprovalPolicy extends CompanyOwnedEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "subject_type", nullable = false, length = 30, updatable = false)
    private ApprovalSubjectType subjectType;

    /** Comma-separated role codes, one per step. */
    @Column(name = "step_roles", nullable = false, length = 200)
    private String stepRoles;

    @Column(name = "admin_may_decide_any_step", nullable = false)
    private boolean adminMayDecideAnyStep = true;
}
