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

/** One box row of an international booking: boxes x weight per box; L x W x H in cm optional. */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "intl_shipment_packages")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class IntlShipmentPackage extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "intl_shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID intlShipmentId;

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Column(name = "boxes", nullable = false)
    private int boxes;

    @Column(name = "weight_per_box", nullable = false, precision = 10, scale = 3)
    private BigDecimal weightPerBox;

    @Column(name = "actual_weight", nullable = false, precision = 10, scale = 3)
    private BigDecimal actualWeight;

    @Column(name = "length_cm", precision = 8, scale = 2)
    private BigDecimal lengthCm;

    @Column(name = "width_cm", precision = 8, scale = 2)
    private BigDecimal widthCm;

    @Column(name = "height_cm", precision = 8, scale = 2)
    private BigDecimal heightCm;

    @Column(name = "chargeable_weight", nullable = false, precision = 10, scale = 3)
    private BigDecimal chargeableWeight;
}
