package com.courier.modules.company.domain;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Drift guard: V270 must insert and grant exactly what {@link MenuPermissionSeeds#ALL} and
 * {@link DefaultPermissionCatalog} declare, code by code.
 */
class OperationsMenuPermissionsMigrationTest {

    private static final Path V270 =
            Path.of("src/main/resources/db/migration/V270__operations_menu_permissions.sql");

    /** One permission row: code, name, module, resource, action, display order. */
    private static final Pattern PERMISSION_ROW = Pattern.compile(
            "SELECT UNHEX\\(REPLACE\\(UUID\\(\\), '-', ''\\)\\), '(OPS_[A-Z_]+)', '([^']+)', '(OPS_[A-Z_]+)',\\s+"
                    + "'([a-z-]+)', '([A-Z_]+)', (\\d+), NULL, TRUE, 'ACTIVE'");

    /** Within one grant statement: the permission it joins and the role list. */
    private static final Pattern GRANT = Pattern.compile(
            "JOIN permissions p ON p\\.permission_code = '(OPS_[A-Z_]+)' AND p\\.deleted = 0\\s+"
                    + "WHERE r\\.role_code IN \\(([^)]*)\\)");

    /** Within one grant statement: the legacy code a role must already hold, when there is one. */
    private static final Pattern LEGACY = Pattern.compile("lp\\.permission_code = '([A-Z_]+)'");

    private static final Pattern MENU_UPDATE = Pattern.compile(
            "UPDATE menu_items SET permission_module = '(OPS_[A-Z_]+)'[^;]*?WHERE code = '([a-z-]+)' AND deleted = FALSE;");

    private static String sql;

    @BeforeAll
    static void read() throws IOException {
        sql = Files.readString(V270);
    }

    private static Map<String, MenuPermissionSeeds.Seed> seeds() {
        return MenuPermissionSeeds.ALL.stream()
                .collect(Collectors.toMap(MenuPermissionSeeds.Seed::code, s -> s));
    }

    private static Map<String, Permission> catalog() {
        Map<String, Permission> byCode = new HashMap<>();
        DefaultPermissionCatalog.matrix().forEach((module, actions) -> {
            if (!module.name().startsWith("OPS_")) {
                return;
            }
            for (PermissionAction action : actions) {
                Permission p = new Permission();
                p.setModule(module);
                p.setAction(action);
                p.applyInvariants();
                byCode.put(p.getPermissionCode(), p);
            }
        });
        return byCode;
    }

    private static List<String> grantStatements() {
        return Arrays.stream(sql.split(";"))
                .filter(s -> s.contains("INSERT INTO role_permissions")).toList();
    }

    @Test
    @DisplayName("inserts one permission row per seed, with the catalogue's module, action, name and order")
    void permissionRowsMatchCatalogue() {
        Matcher m = PERMISSION_ROW.matcher(sql);
        Map<String, String[]> rows = new LinkedHashMap<>();
        while (m.find()) {
            assertThat(rows.put(m.group(1), new String[]{m.group(2), m.group(3), m.group(4), m.group(5), m.group(6)}))
                    .as("duplicate permission row %s", m.group(1)).isNull();
        }
        assertThat(rows.keySet()).containsExactlyInAnyOrderElementsOf(seeds().keySet());

        Map<String, Permission> catalog = catalog();
        rows.forEach((code, row) -> {
            Permission expected = catalog.get(code);
            assertThat(expected).as("catalogue has %s", code).isNotNull();
            assertThat(row[0]).as("name of %s", code).isEqualTo(expected.getPermissionName());
            assertThat(row[1]).as("module of %s", code).isEqualTo(expected.getModule().name());
            assertThat(row[3]).as("action of %s", code).isEqualTo(expected.getAction().name());
            assertThat(Integer.parseInt(row[4])).as("order of %s", code).isEqualTo(expected.getDisplayOrder());
            // Each NOT EXISTS guard names the same code, so the insert is idempotent.
            assertThat(sql).contains("WHERE NOT EXISTS (SELECT 1 FROM permissions x WHERE x.permission_code = '" + code + "');");
        });
    }

    @Test
    @DisplayName("one grant per seed, with exactly the seed's roles and legacy code")
    void grantsMatchSeeds() {
        Map<String, MenuPermissionSeeds.Seed> grants = new LinkedHashMap<>();
        for (String statement : grantStatements()) {
            Matcher m = GRANT.matcher(statement);
            assertThat(m.find()).as("grant shape: %s", statement).isTrue();
            Set<String> roles = Arrays.stream(m.group(2).split(","))
                    .map(s -> s.trim().replace("'", ""))
                    .collect(Collectors.toSet());
            Matcher legacy = LEGACY.matcher(statement);
            var parsed = new MenuPermissionSeeds.Seed(m.group(1), roles, legacy.find() ? legacy.group(1) : null);
            assertThat(grants.put(m.group(1), parsed)).as("duplicate grant for %s", m.group(1)).isNull();
        }
        assertThat(grants).containsExactlyInAnyOrderEntriesOf(seeds());
    }

    @Test
    @DisplayName("every grant spares a soft-deleted grant, skips inactive roles and lets COMPANY_ADMIN bypass legacy")
    void grantGuards() {
        List<String> statements = grantStatements();
        assertThat(statements).hasSize(MenuPermissionSeeds.ALL.size());
        assertThat(statements).allSatisfy(s -> {
            assertThat(s).contains("r.deleted = 0 AND r.status = 'ACTIVE'");
            assertThat(s).contains("AND NOT EXISTS (SELECT 1 FROM role_permissions x");
            if (s.contains("lp.permission_code")) {
                assertThat(s).contains("r.role_code = 'COMPANY_ADMIN' OR EXISTS (SELECT 1 FROM role_permissions lp");
                assertThat(s).contains("lp.deleted = 0");
            }
        });
    }

    @Test
    @DisplayName("each of the 16 Operations menus names its OPS module")
    void menuRowsNameTheirModule() {
        Matcher m = MENU_UPDATE.matcher(sql);
        Map<String, String> modules = new HashMap<>();
        while (m.find()) {
            modules.put(m.group(2), m.group(1));
        }
        assertThat(modules).containsOnly(
                Map.entry("booking", "OPS_BOOKING"),
                Map.entry("business-booking", "OPS_BUSINESS_BOOKING"),
                Map.entry("shipment-search", "OPS_SHIPMENT_SEARCH"),
                Map.entry("track", "OPS_TRACK"),
                Map.entry("manifest", "OPS_LOADING_SHEET"),
                Map.entry("weigh-boxes", "OPS_WEIGH_BOXES"),
                Map.entry("dispatch", "OPS_THC"),
                Map.entry("receive", "OPS_IN_SCAN"),
                Map.entry("pending-delivery", "OPS_PENDING_DELIVERY"),
                Map.entry("out-for-delivery", "OPS_DRS"),
                Map.entry("delivery", "OPS_DELIVERY"),
                Map.entry("undelivered", "OPS_UNDELIVERED"),
                Map.entry("returns", "OPS_RETURNS"),
                Map.entry("pod-review", "OPS_POD_REVIEW"),
                Map.entry("pod-company-upload", "OPS_POD_COMPANY_UPLOAD"),
                Map.entry("pod-bulk-upload", "OPS_POD_BULK_UPLOAD"));
    }
}
