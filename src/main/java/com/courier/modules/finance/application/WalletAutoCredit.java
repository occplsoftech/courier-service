package com.courier.modules.finance.application;

import com.courier.modules.finance.domain.Wallet;
import com.courier.modules.finance.domain.WalletRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.UUID;

/**
 * Branch wallet auto credit (V242). When a debit would leave a branch wallet below its floor (default 7000), the company
 * first credits it back up to its target (default 10000), so the branch keeps booking. The credit is owed: the wallet's
 * {@code autoCreditDue} grows by it, and the branch's next recharge pays it back first. A company sets the floor, the
 * target, on/off and, optionally, the most a branch may owe; a branch may have its own floor, target and on/off.
 */
@Service
@RequiredArgsConstructor
public class WalletAutoCredit {

    public static final BigDecimal DEFAULT_BELOW = new BigDecimal("7000.0000");
    public static final BigDecimal DEFAULT_TARGET = new BigDecimal("10000.0000");

    private static final String ADMIN_OR_FINANCE = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + com.courier.modules.company.domain.DefaultRoleCatalog.FINANCE_USER + "')";
    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    private final NamedParameterJdbcTemplate jdbc;
    private final WalletRepository walletRepository;

    /** The company's setting. {@code maxDue} null: no limit on what a branch may owe. */
    public record Config(boolean enabled, BigDecimal below, BigDecimal target, BigDecimal maxDue) {}

    /** What applies to one wallet: its branch's own values over the company's. */
    public record Rule(boolean enabled, BigDecimal below, BigDecimal target, BigDecimal maxDue) {}

    /** A branch's own values (null = the company's), what applies, and what it owes. */
    public record BranchSetting(UUID branchId, Boolean enabled, BigDecimal below, BigDecimal target, Rule effective,
                                BigDecimal due) {}

    // ------------------------------------------------------------------ the rule

    /** How much to credit before a debit that leaves {@code projected}; zero when none. Pure, for the money path. */
    static BigDecimal topUp(Rule rule, BigDecimal projected, BigDecimal due) {
        if (rule == null || !rule.enabled() || projected.compareTo(rule.below()) >= 0) return Wallet.ZERO;
        BigDecimal amount = rule.target().subtract(projected);
        if (rule.maxDue() != null) amount = amount.min(rule.maxDue().subtract(Wallet.normalise(due)));
        return amount.signum() > 0 ? amount.setScale(Wallet.MONEY_SCALE, RoundingMode.HALF_UP) : Wallet.ZERO;
    }

    /** How much of a recharge pays back what is owed: the due, at most the recharge and the balance. */
    static BigDecimal repayment(BigDecimal due, BigDecimal credited, BigDecimal available) {
        BigDecimal amount = Wallet.normalise(due).min(Wallet.normalise(credited)).min(Wallet.normalise(available));
        return amount.signum() > 0 ? amount : Wallet.ZERO;
    }

    /** The rule for a branch wallet; disabled for a customer wallet. No caller check: the money path asks. */
    Rule ruleFor(Wallet wallet, UUID companyId) {
        if (wallet.isCustomerWallet()) return new Rule(false, Wallet.ZERO, Wallet.ZERO, null);
        return rule(wallet, config(companyId));
    }

    private static Rule rule(Wallet wallet, Config c) {
        boolean enabled = wallet.getAutoCreditEnabled() != null ? wallet.getAutoCreditEnabled() : c.enabled();
        BigDecimal below = wallet.getAutoCreditBelow() != null ? wallet.getAutoCreditBelow() : c.below();
        BigDecimal target = wallet.getAutoCreditTarget() != null ? wallet.getAutoCreditTarget() : c.target();
        // A branch's floor above the company's target (or the reverse) is caught when saved; guard anyway.
        return new Rule(enabled && target.compareTo(below) > 0, below, target, c.maxDue());
    }

    Config config(UUID companyId) {
        List<Config> rows = jdbc.query("""
                SELECT enabled, below_amount, target_amount, max_due FROM wallet_auto_credit_config WHERE company_id = :c""",
                new MapSqlParameterSource("c", bytes(companyId)),
                (rs, i) -> new Config(rs.getBoolean("enabled"), rs.getBigDecimal("below_amount"),
                        rs.getBigDecimal("target_amount"), rs.getBigDecimal("max_due")));
        return rows.isEmpty() ? new Config(true, DEFAULT_BELOW, DEFAULT_TARGET, null) : rows.get(0);
    }

    // ------------------------------------------------------------------ settings

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN_OR_FINANCE)
    public Config companyConfig() {
        return config(CompanyContext.requireCompanyId());
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public Config saveCompanyConfig(Config c) {
        UUID companyId = CompanyContext.requireCompanyId();
        validate(c.below(), c.target());
        if (c.maxDue() != null && c.maxDue().signum() < 0) throw new BusinessRuleException("The limit cannot be negative.");
        jdbc.update("""
                INSERT INTO wallet_auto_credit_config (company_id, enabled, below_amount, target_amount, max_due, updated_at, updated_by)
                VALUES (:c, :enabled, :below, :target, :maxDue, UTC_TIMESTAMP(6), :by)
                ON DUPLICATE KEY UPDATE enabled = VALUES(enabled), below_amount = VALUES(below_amount),
                  target_amount = VALUES(target_amount), max_due = VALUES(max_due), updated_at = VALUES(updated_at),
                  updated_by = VALUES(updated_by)""",
                new MapSqlParameterSource("c", bytes(companyId)).addValue("enabled", c.enabled())
                        .addValue("below", c.below()).addValue("target", c.target()).addValue("maxDue", c.maxDue())
                        .addValue("by", SecurityUtils.getCurrentUser().map(u -> bytes(u.userId())).orElse(null)));
        return config(companyId);
    }

    /** Every branch wallet's own values, what applies to it and what it owes, for the settings screen. */
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN_OR_FINANCE)
    public List<BranchSetting> branches() {
        UUID companyId = CompanyContext.requireCompanyId();
        Config c = config(companyId);
        return walletRepository.findBranchWalletsWithinCompany(companyId).stream().map(w -> setting(w, c)).toList();
    }

    /** A branch's own on/off, floor and target; null clears each back to the company's. */
    @Transactional
    @PreAuthorize(ADMIN)
    public BranchSetting saveBranch(UUID branchId, Boolean enabled, BigDecimal below, BigDecimal target) {
        UUID companyId = CompanyContext.requireCompanyId();
        Wallet wallet = walletRepository.lockByBranchIdWithinCompany(branchId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Wallet", branchId));
        Config c = config(companyId);
        validate(below != null ? below : c.below(), target != null ? target : c.target());
        wallet.setAutoCreditEnabled(enabled);
        wallet.setAutoCreditBelow(below);
        wallet.setAutoCreditTarget(target);
        walletRepository.save(wallet);
        return setting(wallet, c);
    }

    private static BranchSetting setting(Wallet w, Config c) {
        return new BranchSetting(w.getBranchId(), w.getAutoCreditEnabled(), w.getAutoCreditBelow(), w.getAutoCreditTarget(),
                rule(w, c), Wallet.normalise(w.getAutoCreditDue()));
    }

    private static void validate(BigDecimal below, BigDecimal target) {
        if (below == null || target == null || below.signum() < 0) {
            throw new BusinessRuleException("Set the balance to credit below and the balance to keep.");
        }
        if (target.compareTo(below) <= 0) {
            throw new BusinessRuleException("The balance to keep must be more than the balance to credit below.");
        }
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
