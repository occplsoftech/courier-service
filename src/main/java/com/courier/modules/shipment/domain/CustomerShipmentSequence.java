package com.courier.modules.shipment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.UUID;

/**
 * One row per business customer: the counter behind their own shipment numbers ({@code "<CUSTOMER_CODE><serial>"}, e.g. VIWA0001, V223).
 * Only accessed through {@link CustomerShipmentSequenceRepository}'s native upsert; this entity exists so Spring Data has a
 * table to attach the repository to.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "customer_shipment_sequences")
public class CustomerShipmentSequence {

    @Id
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "customer_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID customerId;

    @Column(name = "sequence_value", nullable = false)
    private long sequenceValue;
}
