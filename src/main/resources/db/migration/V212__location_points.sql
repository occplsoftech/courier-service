-- =============================================================================
-- Delivery-person location history (Release 2).
--
-- Points are sent in batches by the app while a duty session (V211) is open, and
-- purged after 30 days by LocationPurgeJob. This is append-only telemetry: rows are
-- never updated or soft-deleted, so unlike other tables there are no audit,
-- deleted or version columns. The purge hard-deletes.
--
-- duty_session_id and user_id are cross-module references with no physical FK
-- (same convention as duty_sessions.branch_id).
-- =============================================================================

CREATE TABLE location_points (
    id              BINARY(16)    NOT NULL,
    company_id      BINARY(16)    NOT NULL,

    user_id         BINARY(16)    NOT NULL,
    duty_session_id BINARY(16)    NOT NULL,

    -- When the phone took the fix / when the server stored it
    recorded_at     DATETIME(6)   NOT NULL,
    received_at     DATETIME(6)   NOT NULL,

    lat             DECIMAL(9,6)  NOT NULL,
    lng             DECIMAL(9,6)  NOT NULL,
    accuracy_m      INT           NULL,
    speed           DECIMAL(6,2)  NULL,
    battery         INT           NULL,

    PRIMARY KEY (id),
    KEY idx_location_points_company_user_recorded (company_id, user_id, recorded_at),
    -- A retried batch must not store a point twice (the service also filters; this is the backstop)
    UNIQUE KEY uk_location_points_session_recorded (duty_session_id, recorded_at),
    -- Lets the nightly purge find expired rows without scanning the table
    KEY idx_location_points_recorded (recorded_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Delivery-person GPS points recorded during duty; append-only, purged after 30 days';
