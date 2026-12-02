-- =============================================================================
-- Delivery-person duty sessions (Release 2).
--
-- A delivery person starts duty, optionally shares location while on it, and ends
-- duty (or a job closes the session after 16 h). Sessions are kept indefinitely as
-- attendance; only location history (a later migration) is purged.
--
-- branch_id is the user's branch at the moment duty started, a snapshot with no
-- physical FK (cross-module reference, same convention as follow_up.branch_id).
-- =============================================================================

CREATE TABLE duty_sessions (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NOT NULL,

    user_id    BINARY(16) NOT NULL,
    branch_id  BINARY(16) NOT NULL,

    started_at DATETIME(6) NOT NULL,
    ended_at   DATETIME(6) NULL,
    -- USER | AUTO
    end_reason VARCHAR(10) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_duty_sessions_company_user_started (company_id, user_id, started_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Delivery-person duty sessions (attendance); location tracking runs only inside an open one';
