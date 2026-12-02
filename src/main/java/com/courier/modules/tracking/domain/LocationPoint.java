package com.courier.modules.tracking.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One GPS fix recorded during a duty session. Append-only telemetry: deliberately does NOT extend
 * {@code BaseEntity} (no audit, soft-delete or version columns; the purge hard-deletes). Because it skips
 * {@code CompanyOwnedEntity}'s listener, {@code companyId} is set explicitly by the service, and the company
 * filter is applied here directly.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "location_points",
        indexes = @Index(name = "idx_location_points_company_user_recorded",
                columnList = "company_id, user_id, recorded_at"))
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
public class LocationPoint implements Persistable<UUID> {

    @Id
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "id", columnDefinition = "BINARY(16)", updatable = false, nullable = false)
    private UUID id = TimeOrderedUuid.generate();

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "company_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID companyId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "user_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID userId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "duty_session_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID dutySessionId;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "lat", nullable = false, precision = 9, scale = 6, updatable = false)
    private BigDecimal lat;

    @Column(name = "lng", nullable = false, precision = 9, scale = 6, updatable = false)
    private BigDecimal lng;

    @Column(name = "accuracy_m", updatable = false)
    private Integer accuracyM;

    @Column(name = "speed", precision = 6, scale = 2, updatable = false)
    private BigDecimal speed;

    @Column(name = "battery", updatable = false)
    private Integer battery;

    // Id is assigned up front, so tell Spring Data a fresh instance is an insert (no pre-select).
    @Transient
    private boolean fresh = true;

    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.fresh = false;
    }
}
