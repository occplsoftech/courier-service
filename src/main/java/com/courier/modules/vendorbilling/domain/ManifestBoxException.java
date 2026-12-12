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
import java.time.Instant;
import java.util.UUID;

/** A short or excess box found when a vendor hub checked a forwarding manifest in (phase 8, V260). */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "manifest_box_exceptions")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ManifestBoxException extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "manifest_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID manifestId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 10)
    private BoxExceptionKind kind;

    @Column(name = "label", nullable = false, updatable = false, length = 80)
    private String label;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "box_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID boxId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID shipmentId;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "resolved_by", columnDefinition = "BINARY(16)")
    private UUID resolvedBy;

    @Column(name = "resolution", length = 300)
    private String resolution;
}
