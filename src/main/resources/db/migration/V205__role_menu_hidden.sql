-- =============================================================================
-- V205 — Menus a role does not see (Assign Permissions → "Show" tick per menu).
--
-- Menu visibility is independent of permissions: a permission module is shared by many menus (SHIPMENT_CREATE
-- covers Cash, Credit, Quick and MSRTC booking), so unticking one menu used to untick them all. A row here hides
-- one menu (menu_items.code, = the sidebar's node id) for one role of one company; no row = shown, so nothing
-- changes for anyone until an admin unticks a menu. A user with several roles sees a menu any of them shows.
-- =============================================================================

CREATE TABLE role_menu_hidden (
    company_id BINARY(16)   NOT NULL,
    role_code  VARCHAR(50)  NOT NULL,
    menu_code  VARCHAR(80)  NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    created_by BINARY(16)   NULL,
    PRIMARY KEY (company_id, role_code, menu_code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Menus hidden from a role (Assign Permissions); absent = shown';
