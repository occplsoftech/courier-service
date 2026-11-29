-- =============================================================================
-- V199 — Users created with a default password must set their own (2026-11-29)
--
-- must_change_password: TRUE for a user created by the user list upload (default password Pass@12345). Sign-in
-- is refused until the user sets their own password at the login screen; then it is cleared. No session is ever
-- issued on the default password.
-- =============================================================================

ALTER TABLE users
    ADD COLUMN must_change_password BOOLEAN NOT NULL DEFAULT FALSE;
