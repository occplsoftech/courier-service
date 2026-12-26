package com.courier.modules.coloaderlane.domain;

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

import java.time.LocalDate;
import java.util.UUID;

/** A route from one hub to another that co-loaders run. One per direction. Its trips are the manifests between the two hubs. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "co_loader_lanes")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CoLoaderLane extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "from_hub_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID fromHubId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "to_hub_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID toHubId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "lane_type", nullable = false, length = 12)
    private LaneType laneType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 10)
    private LaneStatus status = LaneStatus.TRIAL;

    /** Trips from this day (India) count as trial trips. */
    @Column(name = "trial_from", nullable = false)
    private LocalDate trialFrom;

    @Column(name = "live_since")
    private LocalDate liveSince;

    @Column(name = "notes", length = 500)
    private String notes;
}
