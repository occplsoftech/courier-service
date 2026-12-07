package com.courier.modules.partnerapplication.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.time.LocalTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** A PIN code an applicant can serve, and which services they offer there. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "partner_application_pincodes")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class PartnerApplicationPincode extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "application_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "pincode", nullable = false, length = 6)
    private String pincode;

    @Column(name = "zone", length = 150)
    private String zone;

    @Column(name = "area", length = 150)
    private String area;

    @Column(name = "taluka", length = 150)
    private String taluka;

    /** Premium / Document only: the 1st and 2nd delivery cut-off of the day at this PIN code. */
    @Column(name = "first_cutoff_time")
    private LocalTime firstCutoffTime;

    @Column(name = "second_cutoff_time")
    private LocalTime secondCutoffTime;

    @Column(name = "district", length = 150)
    private String district;

    @Column(name = "state", length = 150)
    private String state;

    /** Comma-separated {@link PartnerService} names; read and written through {@link #services()}. */
    @Column(name = "services", nullable = false, length = 100)
    private String services;

    public Set<PartnerService> services() {
        if (services == null || services.isBlank()) {
            return EnumSet.noneOf(PartnerService.class);
        }
        return Arrays.stream(services.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .map(PartnerService::valueOf).collect(Collectors.toCollection(() -> EnumSet.noneOf(PartnerService.class)));
    }

    public void services(Set<PartnerService> chosen) {
        this.services = chosen.stream().sorted().map(Enum::name).collect(Collectors.joining(","));
    }
}
