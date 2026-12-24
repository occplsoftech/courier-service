package com.courier.modules.cashbill.domain;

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
import java.time.LocalDate;
import java.util.UUID;

/** A shipment on a cash bill, with the details and amount it was billed with (V294). */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "cash_bill_shipments")
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CashBillShipment extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "bill_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID billId;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    /** True while the bill is issued, null (never false) once it is cancelled: a unique key allows one live bill per shipment. */
    @Column(name = "live")
    private Boolean live;

    @Column(name = "shipment_number", nullable = false, length = 50)
    private String shipmentNumber;

    @Column(name = "booking_date", nullable = false)
    private LocalDate bookingDate;

    @Column(name = "from_city", length = 120)
    private String fromCity;

    @Column(name = "to_city", length = 120)
    private String toCity;

    @Column(name = "receiver_name", nullable = false, length = 150)
    private String receiverName;

    @Column(name = "number_of_packages", nullable = false)
    private int numberOfPackages;

    @Column(name = "chargeable_weight", nullable = false, precision = 12, scale = 3)
    private BigDecimal chargeableWeight;

    /** What the shipment was charged without GST; the lines add up to the bill's taxable and non-taxable amounts. */
    @Column(name = "amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;
}
