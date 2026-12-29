package com.courier.modules.charge.domain;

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

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What a business customer's booking gets automatically (V195): fuel surcharge, FOV, CFT and COD slabs, for All Modes
 * ({@code serviceTypeId} null) or one service type, for every package type or one. A null field is not set here.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "customer_booking_settings")
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CustomerBookingSetting extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "customer_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID customerId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "service_type_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID serviceTypeId;

    /** For one package type only (V306); null = every package type. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "package_type_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID packageTypeId;

    @Column(name = "fuel_percent", precision = 6, scale = 3)
    private BigDecimal fuelPercent;

    /** FREIGHT or TOTAL. */
    @Column(name = "fuel_on", length = 10)
    private String fuelOn;

    @Column(name = "fov_percent", precision = 6, scale = 3)
    private BigDecimal fovPercent;

    @Column(name = "fov_value_limit", precision = 14, scale = 2)
    private BigDecimal fovValueLimit;

    @Column(name = "fov_percent_above", precision = 6, scale = 3)
    private BigDecimal fovPercentAbove;

    @Column(name = "fov_min", precision = 12, scale = 2)
    private BigDecimal fovMin;

    @Column(name = "cft_surface")
    private Integer cftSurface;

    @Column(name = "cft_air")
    private Integer cftAir;

    /** A parcel is charged on at least this many kg (V305); 0 on a service type = none there. */
    @Column(name = "min_chargeable_weight", precision = 12, scale = 3)
    private BigDecimal minChargeableWeight;

    /** JSON array of {from, to, percent}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "cod_slabs", columnDefinition = "json")
    private String codSlabs;

    public static CustomerBookingSetting of(UUID customerId, UUID serviceTypeId, UUID packageTypeId) {
        CustomerBookingSetting s = new CustomerBookingSetting();
        s.customerId = customerId;
        s.serviceTypeId = serviceTypeId;
        s.packageTypeId = packageTypeId;
        return s;
    }
}
