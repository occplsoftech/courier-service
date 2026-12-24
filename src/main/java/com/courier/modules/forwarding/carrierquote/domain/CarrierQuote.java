package com.courier.modules.forwarding.carrierquote.domain;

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
import java.time.Instant;
import java.util.UUID;

/** One courier service priced for a booking to a PIN code we do not serve (V301), and exactly what was priced. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "carrier_quotes")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CarrierQuote extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "branch_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID branchId;

    @Column(name = "delivery_pincode", nullable = false, updatable = false, length = 10)
    private String deliveryPincode;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "area_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID areaId;

    @Column(name = "city", updatable = false, length = 150)
    private String city;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "customer_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID customerId;

    @Column(name = "weight_kg", nullable = false, updatable = false, precision = 12, scale = 3)
    private BigDecimal weightKg;

    @Column(name = "volume_cm3", nullable = false, updatable = false, precision = 16, scale = 2)
    private BigDecimal volumeCm3;

    @Column(name = "pieces", nullable = false, updatable = false)
    private int pieces;

    @Column(name = "cod_amount", updatable = false, precision = 19, scale = 4)
    private BigDecimal codAmount;

    @Column(name = "provider_code", nullable = false, updatable = false, length = 40)
    private String providerCode;

    @Column(name = "provider_name", nullable = false, updatable = false, length = 80)
    private String providerName;

    @Column(name = "service_code", nullable = false, updatable = false, length = 80)
    private String serviceCode;

    @Column(name = "service_name", nullable = false, updatable = false, length = 150)
    private String serviceName;

    @Column(name = "transport_mode", updatable = false, length = 20)
    private String transportMode;

    @Column(name = "eta_max_days", updatable = false)
    private Integer etaMaxDays;

    @Column(name = "courier_cost", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal courierCost;

    @Column(name = "freight", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal freight;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "booked", nullable = false)
    private boolean booked;
}
