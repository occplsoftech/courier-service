package com.courier.modules.international.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.UUID;

/** International courier master (V249): the courier, its forwarder and its fuel surcharge %. */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "intl_couriers")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class IntlCourier extends CompanyOwnedEntity {

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "forwarder", length = 100)
    private String forwarder;

    @Column(name = "fuel_surcharge_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal fuelSurchargePercent;

    @Builder.Default
    @Column(name = "active", nullable = false)
    private boolean active = true;
}
