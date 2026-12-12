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

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** One thing waiting for (or past) approval. Its steps are copied from the policy when raised. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "approval_requests")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ApprovalRequest extends CompanyOwnedEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "subject_type", nullable = false, length = 30, updatable = false)
    private ApprovalSubjectType subjectType;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "subject_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID subjectId;

    @Column(name = "summary", nullable = false, length = 300)
    private String summary;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "maker_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID makerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private ApprovalStatus status = ApprovalStatus.PENDING;

    @Column(name = "current_step", nullable = false)
    private int currentStep = 1;

    @Column(name = "step_roles", nullable = false, length = 200, updatable = false)
    private String stepRoles;

    @Column(name = "admin_may_decide_any_step", nullable = false, updatable = false)
    private boolean adminMayDecideAnyStep = true;

    @Column(name = "closed_at")
    private Instant closedAt;

    /** The subject while PENDING, null after: the database allows one open request per subject. */
    @Column(name = "pending_key", length = 80)
    private String pendingKey;

    public List<String> steps() {
        return Arrays.stream(stepRoles.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    public int totalSteps() {
        return steps().size();
    }

    /** The role whose holder decides the current step. */
    public String currentRole() {
        return steps().get(currentStep - 1);
    }

    public static String pendingKeyOf(ApprovalSubjectType type, UUID subjectId) {
        return type.name() + ":" + subjectId;
    }
}
