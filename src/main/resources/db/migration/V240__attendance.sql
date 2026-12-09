-- =============================================================================
-- V240 - Staff attendance.
--
-- duty_sessions (V211) becomes the In/Out record of every staff member, not only of delivery people: it gains the place
-- of In and of Out, and the distance and waiting time of tracked people, saved because location_points is purged after
-- 30 days. branch_id may be empty, for head office staff.
-- =============================================================================

ALTER TABLE duty_sessions
    MODIFY COLUMN branch_id BINARY(16) NULL,
    ADD COLUMN in_lat          DECIMAL(9,6) NULL,
    ADD COLUMN in_lng          DECIMAL(9,6) NULL,
    ADD COLUMN in_accuracy_m   INT          NULL,
    ADD COLUMN in_address      VARCHAR(500) NULL,
    ADD COLUMN in_source       VARCHAR(10)  NULL,
    ADD COLUMN out_lat         DECIMAL(9,6) NULL,
    ADD COLUMN out_lng         DECIMAL(9,6) NULL,
    ADD COLUMN out_accuracy_m  INT          NULL,
    ADD COLUMN out_address     VARCHAR(500) NULL,
    ADD COLUMN out_source      VARCHAR(10)  NULL,
    ADD COLUMN distance_m      INT          NULL,
    ADD COLUMN waiting_seconds INT          NULL,
    -- The report reads a whole company by date; the jobs read all companies by date.
    ADD KEY idx_duty_sessions_company_started (company_id, started_at),
    ADD KEY idx_duty_sessions_started (started_at);

-- One person's own shift start; null = the company's.
ALTER TABLE users ADD COLUMN shift_start TIME NULL;

CREATE TABLE attendance_settings (
    id          BINARY(16)  NOT NULL,
    company_id  BINARY(16)  NOT NULL,

    shift_start TIME        NOT NULL DEFAULT '09:00:00',
    -- java.time.DayOfWeek names, comma separated; empty = none
    weekly_off  VARCHAR(80) NOT NULL DEFAULT 'SUNDAY',
    -- No one is absent before this day; null = from the day their account was made
    count_from  DATE        NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_attendance_settings_company (company_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Shift start and weekly off of a company';

-- Existing companies start counting on the day after this release (India), so nobody is absent for a day they could not mark.
INSERT INTO attendance_settings (id, company_id, count_from, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), c.company_id,
       DATE(DATE_ADD(UTC_TIMESTAMP(), INTERVAL 1770 MINUTE)), UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM companies c WHERE c.deleted = FALSE AND c.company_id IS NOT NULL;

-- ATTENDANCE_READ: other people's attendance and the report. Shapes follow V213.
INSERT INTO permissions (id, permission_code, permission_name, module, resource, action,
                         display_order, required_feature_flag, is_system_permission, status,
                         created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), 'ATTENDANCE_READ', 'View Attendance', 'ATTENDANCE',
       'attendance', 'READ', 1760, NULL, TRUE, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = 'ATTENDANCE_READ');

INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code = 'ATTENDANCE_READ' AND p.deleted = 0
WHERE r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER') AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);

INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'attendance-report', 'Attendance Report', 'event_available', '/reports/attendance', 'ATTENDANCE', 20, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM menu_items p WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'attendance-report' OR (x.deleted = FALSE AND x.route = '/reports/attendance'));
