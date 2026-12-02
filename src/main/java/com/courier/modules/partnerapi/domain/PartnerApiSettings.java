package com.courier.modules.partnerapi.domain;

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
import com.courier.shared.security.EncryptedStringConverter;
import jakarta.persistence.Convert;

import java.util.UUID;

/** A business customer's partner API set-up: where API bookings are booked, the AWB series, and where status updates go. */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "partner_api_settings")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class PartnerApiSettings extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "customer_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID customerId;

    @Column(name = "enabled", nullable = false)
    @Builder.Default
    private boolean enabled = true;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "booking_branch_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID bookingBranchId;

    /** AWB = prefix + '-' + 6-digit serial. */
    @Column(name = "awb_prefix", nullable = false, length = 20)
    private String awbPrefix;

    @Column(name = "awb_next", nullable = false)
    @Builder.Default
    private long awbNext = 1;

    @Column(name = "webhook_url", length = 500)
    private String webhookUrl;

    /** Signs every status update (HMAC-SHA256). Encrypted at rest; shown once when set. */
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "webhook_secret_encrypted", length = 1000)
    private String webhookSecret;

    @Column(name = "webhook_enabled", nullable = false)
    @Builder.Default
    private boolean webhookEnabled = false;
}
