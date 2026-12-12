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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One leg on one lane of a rate card: the basis and its numbers. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "rate_lines")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class RateLine extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "card_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID cardId;

    @Column(name = "sort_no", nullable = false)
    private int sortNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "leg", nullable = false, length = 15)
    private Leg leg;

    @Column(name = "dest_pincodes", length = 2000)
    private String destPincodes;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "origin_city_id", columnDefinition = "BINARY(16)")
    private UUID originCityId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "dest_city_id", columnDefinition = "BINARY(16)")
    private UUID destCityId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "dest_district_id", columnDefinition = "BINARY(16)")
    private UUID destDistrictId;

    @Column(name = "dest_zone", length = 50)
    private String destZone;

    @Column(name = "lane_label", length = 200)
    private String laneLabel;

    @Enumerated(EnumType.STRING)
    @Column(name = "basis", nullable = false, length = 20)
    private RateBasis basis;

    @Column(name = "rate")
    private BigDecimal rate;

    @Column(name = "box_rate")
    private BigDecimal boxRate;

    @Column(name = "min_kg")
    private BigDecimal minKg;

    @Column(name = "min_charge")
    private BigDecimal minCharge;

    @Column(name = "excess_rate")
    private BigDecimal excessRate;

    @Column(name = "base_amount")
    private BigDecimal baseAmount;

    @Column(name = "base_kg")
    private BigDecimal baseKg;

    @Column(name = "extra_kg_step")
    private BigDecimal extraKgStep;

    @Column(name = "pct")
    private BigDecimal pct;

    @Enumerated(EnumType.STRING)
    @Column(name = "fallback_basis", length = 20)
    private RateBasis fallbackBasis;

    @Column(name = "fallback_rate")
    private BigDecimal fallbackRate;

    @Enumerated(EnumType.STRING)
    @Column(name = "fixed_mode", length = 15)
    private FixedMode fixedMode;

    @Column(name = "group_amount")
    private BigDecimal groupAmount;

    @Column(name = "group_prorate")
    private Boolean groupProrate;

    @Column(name = "group_lr_cap")
    private Integer groupLrCap;

    @Column(name = "group_over_cap_rate")
    private BigDecimal groupOverCapRate;
}
