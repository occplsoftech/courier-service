package com.courier.modules.partnerapplication.domain;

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

import java.time.LocalTime;
import java.util.UUID;

/** One service a franchise branch offers at one PIN code, with that service's two cut-off times of the day there. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "franchise_service_areas")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class FranchiseServiceArea extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "application_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID applicationId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "branch_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID branchId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "pincode_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID pincodeId;

    @Column(name = "pincode", nullable = false, length = 6, updatable = false)
    private String pincode;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "service", nullable = false, length = 20, updatable = false)
    private PartnerService service;

    @Column(name = "first_cutoff_time", nullable = false)
    private LocalTime firstCutoffTime;

    @Column(name = "second_cutoff_time", nullable = false)
    private LocalTime secondCutoffTime;
}
