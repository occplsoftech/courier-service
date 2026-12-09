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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One In and Out of a staff member; for a delivery person it is their duty. Open while {@link #endedAt} is null. */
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

    /** The user's branch, or hub, when the session started; null for head office staff. No physical FK. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "branch_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID branchId;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    /** {@link #END_USER} or {@link #END_AUTO}; null while open. */
    @Column(name = "end_reason", length = 10)
    private String endReason;

    @Column(name = "in_lat", precision = 9, scale = 6)
    private BigDecimal inLat;

    @Column(name = "in_lng", precision = 9, scale = 6)
    private BigDecimal inLng;

    @Column(name = "in_accuracy_m")
    private Integer inAccuracyM;

    /** Written by {@code PlaceNameJob} too, with its own statement, so a full entity save must not put an old null back. */
    @Column(name = "in_address", length = 500, updatable = false)
    private String inAddress;

    /** APP or WEB. */
    @Column(name = "in_source", length = 10, updatable = false)
    private String inSource;

    @Column(name = "out_lat", precision = 9, scale = 6)
    private BigDecimal outLat;

    @Column(name = "out_lng", precision = 9, scale = 6)
    private BigDecimal outLng;

    @Column(name = "out_accuracy_m")
    private Integer outAccuracyM;

    @Column(name = "out_address", length = 500)
    private String outAddress;

    @Column(name = "out_source", length = 10)
    private String outSource;

    /** Estimates from the location points, written by {@code TripTotalsJob} only. Null for anyone not tracked. */
    @Column(name = "distance_m", insertable = false, updatable = false)
    private Integer distanceM;

    @Column(name = "waiting_seconds", insertable = false, updatable = false)
    private Integer waitingSeconds;

    public boolean isOpen() {
        return endedAt == null;
    }
}
