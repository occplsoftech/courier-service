package com.courier.modules.forwarding.shipway.domain;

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

import java.util.UUID;

/**
 * The Shipway courier a delivery user stands for (V266): a company that forwards by putting shipments on a DRS for a user
 * named after the courier ("Dns Bluedart") gets those rows tracked through Shipway.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "shipway_user_couriers")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ShipwayUserCourier extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "user_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID userId;

    /** Shipway's Carrier Id. */
    @Column(name = "carrier_id", nullable = false)
    private Integer carrierId;

    @Column(name = "carrier_name", length = 80)
    private String carrierName;
}
