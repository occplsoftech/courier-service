-- =============================================================================
-- V281 — Phone push tokens (Firebase Cloud Messaging) of signed-in users.
--
-- One row per device token. The app registers its token after login (POST /api/v1/me/devices) and removes it on
-- logout (DELETE /api/v1/me/devices/{token}). A token belongs to one user at a time: when another user signs in on
-- the same phone, the row moves to that user (upsert on the unique token). FCM answering UNREGISTERED / 404 for a
-- token soft-deletes it. Used first for "New DRS assigned" pushes to delivery boys (QA IS019).
-- =============================================================================
CREATE TABLE IF NOT EXISTS user_device_tokens (
    id           BINARY(16)   NOT NULL,
    company_id   BINARY(16)   NOT NULL,
    user_id      BINARY(16)   NOT NULL,
    token        VARCHAR(512) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'FCM registration token',
    platform     VARCHAR(20)  NOT NULL COMMENT 'ANDROID or IOS',
    app          VARCHAR(40)  NULL COMMENT 'Which app registered it, e.g. SAARTHI',
    last_seen_at TIMESTAMP(6) NOT NULL COMMENT 'Last time the app registered this token',

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_user_device_tokens_token (token),
    KEY idx_user_device_tokens_user (company_id, user_id, deleted)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'FCM push tokens of signed-in users';
