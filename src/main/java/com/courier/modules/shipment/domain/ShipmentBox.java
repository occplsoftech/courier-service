package com.courier.modules.shipment.domain;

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
import java.util.UUID;

/**
 * One labelled box of a shipment: {@code <shipment no>-NNN}, as printed by the label ({@link PackageId}). The unit vendor
 * and co-loader billing scans, weighs and bills. Weight and size stay empty until the box is weighed.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "shipment_boxes")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ShipmentBox extends CompanyOwnedEntity {

    /** Labels print three digits, so a shipment has at most this many boxes. */
    public static final int MAX_BOXES = 999;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    @Column(name = "box_no", nullable = false, updatable = false)
    private int boxNo;

    @Column(name = "label", nullable = false, length = 80)
    private String label;

    @Column(name = "actual_kg", precision = 10, scale = 3)
    private BigDecimal actualKg;

    @Column(name = "length_cm", precision = 8, scale = 2)
    private BigDecimal lengthCm;

    @Column(name = "width_cm", precision = 8, scale = 2)
    private BigDecimal widthCm;

    @Column(name = "height_cm", precision = 8, scale = 2)
    private BigDecimal heightCm;

    @Column(name = "weighed_at")
    private Instant weighedAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "weighed_by", columnDefinition = "BINARY(16)")
    private UUID weighedBy;

    /** Phase 8 (vendor billing): a scale reading or typed in; typed weights keep a photo of the reading. */
    @Enumerated(EnumType.STRING)
    @Column(name = "weigh_source", length = 10)
    private WeighSource weighSource;

    @Column(name = "weigh_photo_url", length = 500)
    private String weighPhotoUrl;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private ShipmentBoxStatus status = ShipmentBoxStatus.ACTIVE;

    /** The printed label of box {@code boxNo}, e.g. {@code 115451-002}. */
    public static String labelOf(String shipmentNumber, int boxNo) {
        return "%s-%03d".formatted(shipmentNumber, boxNo);
    }
}
