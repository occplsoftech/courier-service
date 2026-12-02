package com.courier.modules.tracking.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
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

/** One stretch of time a delivery person was on duty. Open while {@link #endedAt} is null. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "duty_sessions",
        indexes = @Index(name = "idx_duty_sessions_company_user_started",
                columnList = "company_id, user_id, started_at"))
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class DutySession extends CompanyOwnedEntity {

    public static final String END_USER = "USER";
    public static final String END_AUTO = "AUTO";

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "user_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID userId;

    /** The user's branch when duty started; no physical FK. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "branch_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID branchId;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    /** {@link #END_USER} or {@link #END_AUTO}; null while open. */
    @Column(name = "end_reason", length = 10)
    private String endReason;

    public boolean isOpen() {
        return endedAt == null;
    }
}
