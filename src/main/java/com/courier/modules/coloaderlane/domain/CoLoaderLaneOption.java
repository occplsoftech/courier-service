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

import java.math.BigDecimal;
import java.util.UUID;

/** The primary or the backup co-loader of a lane, with the terms agreed for it. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "co_loader_lane_options")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CoLoaderLaneOption extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "lane_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID laneId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "slot", nullable = false, length = 10, updatable = false)
    private LaneSlot slot;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "co_loader_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID coLoaderId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "rate_basis", nullable = false, length = 10)
    private LaneRateBasis rateBasis;

    @Column(name = "rate", nullable = false, precision = 12, scale = 2)
    private BigDecimal rate;

    @Column(name = "min_kg", precision = 10, scale = 2)
    private BigDecimal minKg;

    /** Calendar days from departure to arrival; 0 is the same day. */
    @Column(name = "transit_days", nullable = false)
    private int transitDays;

    /** India time, HH:mm. Kept as text: a clock time must not move with the server's time zone. */
    @Column(name = "departs_at", nullable = false, length = 5)
    private String departsAt;

    /** MON,WED,...; null for every day. */
    @Column(name = "departure_days", length = 30)
    private String departureDays;

    @Column(name = "liability", length = 300)
    private String liability;
}
