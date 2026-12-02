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

import java.time.Instant;
import java.util.UUID;

/** An access key + secret pair. The access key is sent on every call; the secret only signs it (never sent). */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "partner_api_keys")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class PartnerApiKey extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "customer_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID customerId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "access_key", nullable = false, length = 40, updatable = false)
    private String accessKey;

    /** Encrypted at rest; the plain secret is shown once, when the key is created. */
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "secret_encrypted", nullable = false, length = 1000, updatable = false)
    private String secret;

    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private String status = "ACTIVE";

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    public boolean isActive() {
        return "ACTIVE".equals(status);
    }
}
