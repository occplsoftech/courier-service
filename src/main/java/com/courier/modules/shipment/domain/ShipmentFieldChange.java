package com.courier.modules.shipment.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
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

import java.time.Instant;
import java.util.UUID;

/**
 * One field a shipment edit changed (V220): its old and new value, who changed it and when. Rows of one save share a
 * {@code changeSet}. Append-only, like the status history: a record of edits that can be rewritten is not evidence.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "shipment_field_changes",
        indexes = @Index(name = "idx_shipment_field_changes_shipment", columnList = "company_id, shipment_id, changed_at"))
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ShipmentFieldChange extends CompanyOwnedEntity {

    /** Where the change came from. */
    public static final String EDIT = "EDIT";
    public static final String BULK_DATE = "BULK_DATE";
    /** Charges priced again for a credit customer (Recalculate charges). */
    public static final String RECALC_CHARGES = "RECALC_CHARGES";
    /** A booking edited from its proforma's line (QA IS015). */
    public static final String INVOICE_EDIT = "INVOICE_EDIT";

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "change_set", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID changeSet;

    @Column(name = "source", nullable = false, length = 20, updatable = false)
    private String source;

    @Column(name = "field_name", nullable = false, length = 60, updatable = false)
    private String fieldName;

    @Column(name = "old_value", length = 1000, updatable = false)
    private String oldValue;

    @Column(name = "new_value", length = 1000, updatable = false)
    private String newValue;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "changed_by", columnDefinition = "BINARY(16)", updatable = false)
    private UUID changedBy;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private Instant changedAt;
}
