-- =============================================================================
-- V242 — Branch wallet auto credit: when a debit would leave a branch wallet below a floor (default 7000), the
-- company credits it back up to a target (default 10000) first. The credit is owed: the wallet's auto_credit_due
-- grows by it, and the branch's next recharge (online or manual) pays the due back first.
--
-- wallet_auto_credit_config: one row per company (none = defaults: on, 7000, 10000, no limit on the due).
-- wallets.auto_credit_*: a branch's own floor / target / on-off (NULL = the company's), and what it owes.
-- =============================================================================

CREATE TABLE IF NOT EXISTS wallet_auto_credit_config (
    company_id   BINARY(16)    NOT NULL,
    enabled      BOOLEAN       NOT NULL DEFAULT TRUE,
    below_amount DECIMAL(19,4) NOT NULL DEFAULT 7000.0000 COMMENT 'credit when a debit would leave less than this',
    target_amount DECIMAL(19,4) NOT NULL DEFAULT 10000.0000 COMMENT 'credit back up to this',
    max_due      DECIMAL(19,4) NULL COMMENT 'most a branch may owe in auto credit; NULL = no limit',
    updated_at   TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_by   BINARY(16)    NULL,
    PRIMARY KEY (company_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Branch wallet auto credit: floor, target and limit per company';

ALTER TABLE wallets
    ADD COLUMN auto_credit_due DECIMAL(19,4) NOT NULL DEFAULT 0.0000 COMMENT 'auto credit the branch still owes',
    ADD COLUMN auto_credit_enabled BOOLEAN NULL COMMENT 'branch override; NULL = company setting',
    ADD COLUMN auto_credit_below DECIMAL(19,4) NULL COMMENT 'branch override; NULL = company setting',
    ADD COLUMN auto_credit_target DECIMAL(19,4) NULL COMMENT 'branch override; NULL = company setting';

-- Menu tree: Finance > Wallet Auto Credit (/finance/branch-wallet/auto-credit), as courier-web navigation.config.ts.
SET @now = UTC_TIMESTAMP(6);
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'wallet-auto-credit', 'Wallet Auto Credit', 'autorenew', '/finance/branch-wallet/auto-credit', 'WALLET', 5, TRUE, TRUE, @now, @now, FALSE, 0
FROM menu_items p WHERE p.code = 'finance' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'wallet-auto-credit' OR (x.deleted = FALSE AND x.route = '/finance/branch-wallet/auto-credit'));
