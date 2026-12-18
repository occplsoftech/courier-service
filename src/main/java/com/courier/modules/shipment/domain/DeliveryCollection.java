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
 * What a delivery person collects at the door for a To-Pay / COD shipment: cash, or online through a single-use
 * Razorpay UPI QR (PAID once Razorpay reports the payment). One per shipment.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "delivery_collections")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class DeliveryCollection extends CompanyOwnedEntity {

    public enum Method { CASH, ONLINE }

    public enum Status { PENDING, PAID }

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;
    @Column(name = "shipment_number", nullable = false, length = 40) private String shipmentNumber;
    /** The delivery branch. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "branch_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID branchId;
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "delivery_user_id", columnDefinition = "BINARY(16)")
    private UUID deliveryUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false, length = 20) private Method method;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20) private Status status;
    @Column(name = "amount", nullable = false, precision = 19, scale = 4) private BigDecimal amount;

    @Column(name = "gateway_qr_id", length = 64) private String gatewayQrId;
    /** QR ids replaced by a newer one, comma-separated: a payment on one of them still settles this row. */
    @Column(name = "previous_qr_ids", length = 500) private String previousQrIds;
    @Column(name = "qr_image_url", length = 500) private String qrImageUrl;
    @Column(name = "qr_close_by") private Instant qrCloseBy;
    @Column(name = "gateway_payment_id", length = 64) private String gatewayPaymentId;
    @Column(name = "paid_amount", precision = 19, scale = 4) private BigDecimal paidAmount;
    @Column(name = "paid_at") private Instant paidAt;

    public boolean isPaid() {
        return status == Status.PAID;
    }

    /**
     * Paid online for less than is due now (the charges rose after the customer paid): not done, the customer owes the
     * difference. Callers leave a delivered shipment alone.
     */
    public boolean paidShort(BigDecimal due) {
        return isPaid() && method == Method.ONLINE && due != null && due.signum() > 0
                && (paidAmount == null || paidAmount.compareTo(due) < 0);
    }
}
