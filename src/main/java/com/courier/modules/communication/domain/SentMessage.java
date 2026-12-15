package com.courier.modules.communication.domain;

import com.courier.shared.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * One e-mail, WhatsApp or SMS handed to a provider (V268), from any send path. Not a {@code CompanyOwnedEntity}:
 * platform e-mails (password reset, company activation) have no company. Reads filter by company explicitly.
 */
@Entity
@Table(name = "sent_messages")
@Getter
@Setter
@NoArgsConstructor
public class SentMessage extends BaseEntity {

    public enum Status { SENT, FAILED }

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "company_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID companyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 20, updatable = false)
    private CommunicationChannel channel;

    @Column(name = "recipient", nullable = false, length = 320, updatable = false)
    private String recipient;

    @Column(name = "cc", length = 1000, updatable = false)
    private String cc;

    @Column(name = "subject", length = 500, updatable = false)
    private String subject;

    @Column(name = "content", columnDefinition = "MEDIUMTEXT", updatable = false)
    private String content;

    @Column(name = "content_hidden", nullable = false, updatable = false)
    private boolean contentHidden;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20, updatable = false)
    private Status status;

    @Column(name = "error", length = 1000, updatable = false)
    private String error;

    @Column(name = "provider", nullable = false, length = 60, updatable = false)
    private String provider;

    @Column(name = "provider_message_id", length = 255, updatable = false)
    private String providerMessageId;

    @Column(name = "sent_at", nullable = false, updatable = false)
    private Instant sentAt;

    /** A log-only provider wrote the message to the server log instead of sending it. */
    public boolean isLogOnly() {
        return provider != null && provider.startsWith("LogOnly");
    }
}
