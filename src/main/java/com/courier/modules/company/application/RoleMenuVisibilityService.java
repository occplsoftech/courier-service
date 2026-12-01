package com.courier.modules.company.application;

import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Which menus each role of a company sees (Assign Permissions → "Show"), independent of permissions. A permission
 * module is shared by many menus, so a menu's own visibility is kept here: one row per hidden (role, menu).
 */
@Service
@RequiredArgsConstructor
public class RoleMenuVisibilityService {

    /** Roles that always see every menu, so an admin can never hide this screen from themselves. */
    static final Set<String> ALWAYS_SEE_ALL = Set.of("COMPANY_ADMIN", "SUPER_ADMIN", "PLATFORM_ADMIN");

    private final NamedParameterJdbcTemplate jdbc;

    /** The menus hidden from {@code roleCode} in the caller's company. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public List<String> hiddenForRole(String roleCode) {
        AuthenticatedUser me = SecurityUtils.requireCurrentUser();
        return jdbc.queryForList("SELECT menu_code FROM role_menu_hidden WHERE company_id = :c AND role_code = :r ORDER BY menu_code",
                new MapSqlParameterSource("c", TimeOrderedUuid.toBytes(requireCompany(me))).addValue("r", norm(roleCode)), String.class);
    }

    /** Replaces the menus hidden from {@code roleCode} with {@code menuCodes}. */
    @Transactional
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public List<String> setHiddenForRole(String roleCode, Collection<String> menuCodes) {
        AuthenticatedUser me = SecurityUtils.requireCurrentUser();
        String role = norm(roleCode);
        if (ALWAYS_SEE_ALL.contains(role)) {
            throw new BusinessRuleException("A company admin always sees every menu.");
        }
        byte[] company = TimeOrderedUuid.toBytes(requireCompany(me));
        jdbc.update("DELETE FROM role_menu_hidden WHERE company_id = :c AND role_code = :r",
                new MapSqlParameterSource("c", company).addValue("r", role));
        Set<String> codes = new LinkedHashSet<>();
        if (menuCodes != null) {
            for (String m : menuCodes) if (m != null && !m.isBlank()) codes.add(m.trim());
        }
        Timestamp now = Timestamp.from(Instant.now());
        for (String m : codes) {
            jdbc.update("INSERT INTO role_menu_hidden (company_id, role_code, menu_code, created_at, created_by) VALUES (:c, :r, :m, :t, :u)",
                    new MapSqlParameterSource("c", company).addValue("r", role).addValue("m", m).addValue("t", now)
                            .addValue("u", me.userId() == null ? null : TimeOrderedUuid.toBytes(me.userId())));
        }
        return List.copyOf(codes);
    }

    /**
     * The menus hidden from the signed-in user: hidden from every one of their roles (a menu any role shows stays).
     * None for an admin. Each with its route, so the sidebar can match it by id or by route.
     */
    @Transactional(readOnly = true)
    public List<HiddenMenu> hiddenForMe() {
        AuthenticatedUser me = SecurityUtils.requireCurrentUser();
        if (me.companyId() == null || me.roles() == null || me.roles().isEmpty()) return List.of();
        Set<String> roles = new HashSet<>();
        for (String r : me.roles()) roles.add(norm(r));
        if (roles.stream().anyMatch(ALWAYS_SEE_ALL::contains)) return List.of();
        return jdbc.query("""
                SELECT h.menu_code, MAX(m.route) AS route FROM role_menu_hidden h
                LEFT JOIN menu_items m ON m.code = h.menu_code AND m.deleted = FALSE
                WHERE h.company_id = :c AND h.role_code IN (:roles)
                GROUP BY h.menu_code HAVING COUNT(DISTINCT h.role_code) = :n
                ORDER BY h.menu_code""",
                new MapSqlParameterSource("c", TimeOrderedUuid.toBytes(me.companyId())).addValue("roles", roles).addValue("n", roles.size()),
                (rs, i) -> new HiddenMenu(rs.getString("menu_code"), rs.getString("route")));
    }

    public record HiddenMenu(String code, String route) {
    }

    private static String norm(String role) {
        String r = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        return r.startsWith("ROLE_") ? r.substring(5) : r;
    }

    private static UUID requireCompany(AuthenticatedUser me) {
        if (me.companyId() == null) throw new BusinessRuleException("No company is bound to this request.");
        return me.companyId();
    }
}
