-- =============================================================================
-- V268 — Log of every e-mail, WhatsApp and SMS sent (owner, 2026-12-15)
--
-- One row per message handed to a provider, from any part of the system: shipment notifications, daily reports,
-- booking summaries, invoices, account e-mails and one-time codes. Written next to the provider, so no send path
-- can skip it, in its own transaction, so a send whose caller rolls back is still recorded.
-- One-time codes and sign-in e-mails are stored with subject and text hidden (content_hidden).
-- company_id is NULL for platform e-mails (password reset, company activation).
-- =============================================================================

CREATE TABLE sent_messages (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NULL,

    channel     VARCHAR(20)   NOT NULL COMMENT 'EMAIL, WHATSAPP or SMS',
    recipient   VARCHAR(320)  NOT NULL,
    cc          VARCHAR(1000) NULL,
    subject     VARCHAR(500)  NULL COMMENT 'E-mail subject, or the WhatsApp template name',
    content     MEDIUMTEXT    NULL COMMENT 'E-mail HTML, SMS text, or WhatsApp template values; NULL when hidden',
    content_hidden BOOLEAN    NOT NULL DEFAULT FALSE,
    status      VARCHAR(20)   NOT NULL COMMENT 'SENT or FAILED',
    error       VARCHAR(1000) NULL,
    provider    VARCHAR(60)   NOT NULL COMMENT 'Provider class; LogOnly* = not really sent (dev / not set up)',
    provider_message_id VARCHAR(255) NULL,
    sent_at     TIMESTAMP(6)  NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_sent_messages_company_time (company_id, sent_at),
    KEY idx_sent_messages_time (sent_at),
    KEY idx_sent_messages_recipient (recipient)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Every e-mail, WhatsApp and SMS handed to a provider';
