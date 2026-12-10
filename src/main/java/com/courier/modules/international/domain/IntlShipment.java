package com.courier.modules.international.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

/**
 * An international export / import booking (V249). The courier's airway number ({@code awbNo}) is the shipment
 * number, unique in the company. Courier name, forwarder and fuel % are copied from the courier master at booking.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "intl_shipments")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class IntlShipment extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "branch_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID branchId;

    @Column(name = "booking_date", nullable = false)
    private java.time.LocalDate bookingDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "direction", length = 10, nullable = false)
    private IntlEnums.Direction direction;

    @Enumerated(EnumType.STRING)
    @Column(name = "bill_type", length = 10, nullable = false)
    private IntlEnums.BillType billType;

    @Enumerated(EnumType.STRING)
    @Column(name = "product", length = 20, nullable = false)
    private IntlEnums.Product product;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "courier_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID courierId;

    @Column(name = "courier_name", length = 100, nullable = false)
    private String courierName;

    @Column(name = "forwarder", length = 100)
    private String forwarder;

    @Column(name = "awb_no", length = 40, nullable = false)
    private String awbNo;

    @Column(name = "forward_no", length = 60)
    private String forwardNo;

    @Column(name = "description", length = 500)
    private String description;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "customer_id", columnDefinition = "BINARY(16)")
    private UUID customerId;

    @Column(name = "consigner_name", length = 150, nullable = false)
    private String consignerName;

    @Column(name = "consigner_contact", length = 20, nullable = false)
    private String consignerContact;

    @Column(name = "consigner_address", length = 500, nullable = false)
    private String consignerAddress;

    @Column(name = "consigner_pincode", length = 10)
    private String consignerPincode;

    @Column(name = "consigner_state", length = 100)
    private String consignerState;

    @Column(name = "consigner_city", length = 100)
    private String consignerCity;

    @Enumerated(EnumType.STRING)
    @Column(name = "kyc_type", length = 20)
    private IntlEnums.KycType kycType;

    @Column(name = "kyc_number", length = 40)
    private String kycNumber;

    @Column(name = "consignee_name", length = 150, nullable = false)
    private String consigneeName;

    @Column(name = "consignee_company", length = 150)
    private String consigneeCompany;

    @Column(name = "consignee_address", length = 500, nullable = false)
    private String consigneeAddress;

    @Column(name = "consignee_city", length = 100)
    private String consigneeCity;

    @Column(name = "consignee_zipcode", length = 20)
    private String consigneeZipcode;

    @Column(name = "country_code", length = 3, nullable = false)
    private String countryCode;

    @Column(name = "country_name", length = 100, nullable = false)
    private String countryName;

    @Column(name = "consignee_contact", length = 25)
    private String consigneeContact;

    @Column(name = "consignee_email", length = 150)
    private String consigneeEmail;

    @Column(name = "total_boxes", nullable = false)
    private int totalBoxes;

    @Column(name = "actual_weight", nullable = false, precision = 10, scale = 3)
    private BigDecimal actualWeight;

    @Column(name = "chargeable_weight", nullable = false, precision = 10, scale = 3)
    private BigDecimal chargeableWeight;

    @Column(name = "freight_charge", nullable = false, precision = 12, scale = 2)
    private BigDecimal freightCharge;

    @Column(name = "destination_charge", nullable = false, precision = 12, scale = 2)
    private BigDecimal destinationCharge;

    @Column(name = "ess_charge", nullable = false, precision = 12, scale = 2)
    private BigDecimal essCharge;

    @Column(name = "transport_charge", nullable = false, precision = 12, scale = 2)
    private BigDecimal transportCharge;

    @Column(name = "clearance_charge", nullable = false, precision = 12, scale = 2)
    private BigDecimal clearanceCharge;

    @Column(name = "other_charge", nullable = false, precision = 12, scale = 2)
    private BigDecimal otherCharge;

    @Column(name = "total_charge", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalCharge;

    @Column(name = "fuel_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal fuelPercent;

    @Column(name = "fuel_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal fuelAmount;

    @Column(name = "sub_total", nullable = false, precision = 12, scale = 2)
    private BigDecimal subTotal;

    @Column(name = "cgst_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal cgstAmount;

    @Column(name = "sgst_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal sgstAmount;

    @Column(name = "igst_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal igstAmount;

    @Column(name = "grand_total", nullable = false, precision = 12, scale = 2)
    private BigDecimal grandTotal;

    @Enumerated(EnumType.STRING)
    @Column(name = "pay_by", length = 20, nullable = false)
    private IntlEnums.PayBy payBy;

    @Column(name = "ref_no", length = 60)
    private String refNo;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 12, nullable = false)
    private IntlEnums.Status status = IntlEnums.Status.BOOKED;

    @Column(name = "cancelled_at")
    private java.time.Instant cancelledAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "cancelled_by", columnDefinition = "BINARY(16)")
    private UUID cancelledBy;

    @Column(name = "cancel_reason", length = 255)
    private String cancelReason;

    public boolean isCancelled() {
        return status == IntlEnums.Status.CANCELLED;
    }
}
