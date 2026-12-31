package com.courier.modules.shipment.application.legacy;

import com.courier.CourierApplication;
import com.courier.modules.shipment.application.ShipmentChangeLog;
import com.courier.modules.shipment.application.legacy.LegacyCustomerAssignService.Assigned;
import com.courier.modules.shipment.application.legacy.LegacyCustomerAssignService.Assignment;
import com.courier.modules.shipment.application.legacy.LegacyCustomerAssignService.Name;
import com.courier.modules.shipment.application.legacy.LegacyCustomerAssignService.Scope;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Assign Customers against a real MySQL. Runs only when a datasource is given ({@code -Dspring.datasource.url=...});
 * rolled back afterwards.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class LegacyCustomerAssignIT {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);
    private static final Scope CREDIT = new Scope(null, null, true);

    @Autowired private LegacyCustomerAssignService service;
    @Autowired private ShipmentChangeLog changeLog;
    @Autowired private JdbcTemplate jdbc;

    private final UUID company = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final UUID tbb = UUID.randomUUID();
    private final UUID paid = UUID.randomUUID();
    private final Map<String, UUID> ids = new HashMap<>();
    private UUID city;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(company);
        signIn(Roles.COMPANY_ADMIN);
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        mode(tbb, "TBB", true);
        mode(paid, "PAID", false);
        city = customer(company, "BUSINESS", "City Express Services");
        shipment(company, "1", "CITY EXPRESS", tbb, null, "L1", DAY);
        shipment(company, "2", "City Express", tbb, null, "L2", DAY.plusDays(5));
        shipment(company, "3", "CITY EXPRESS", paid, null, "L3", DAY);
        shipment(company, "4", "CITY EXPRESS", tbb, customer(company, "BUSINESS", "Someone"), "L4", DAY);
        shipment(company, "5", "CITY EXPRESS", tbb, null, null, DAY);          // booked here
        shipment(other, "6", "CITY EXPRESS", tbb, null, "L6", DAY);
        shipment(company, "7", "SCHINDLER", tbb, null, "L7", DAY);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void listsImportedShipmentsWithoutACustomerByName() {
        assertThat(service.names(CREDIT)).hasSize(2);
        Name first = service.names(CREDIT).get(0);
        assertThat(first.consigner()).isEqualToIgnoringCase("CITY EXPRESS");
        assertThat(first.shipments()).isEqualTo(2);
        assertThat(first.firstBooked()).isEqualTo(DAY);
        assertThat(first.lastBooked()).isEqualTo(DAY.plusDays(5));
        assertThat(service.names(new Scope(null, null, false)).get(0).shipments()).isEqualTo(3);
        assertThat(service.names(new Scope(DAY, DAY, true)).get(0).shipments()).isEqualTo(1);
    }

    @Test
    void linksOnlyThoseShipmentsAndChangesNothingElse() {
        Map<String, Object> before = row("1");

        List<Assigned> done = service.assign(CREDIT, List.of(new Assignment("CITY EXPRESS", city)));

        assertThat(done).containsExactly(new Assigned("CITY EXPRESS", city, 2));
        assertThat(ids.keySet()).filteredOn(n -> java.util.Arrays.equals((byte[]) row(n).get("business_customer_id"), bytes(city)))
                .containsExactlyInAnyOrder("1", "2");
        Map<String, Object> after = row("1");
        assertThat(after.keySet()).filteredOn(k -> !java.util.Objects.deepEquals(before.get(k), after.get(k)))
                .contains("business_customer_id", "version")
                .isSubsetOf("business_customer_id", "version", "updated_at", "updated_by");
        assertThat(changeLog.list(company, ids.get("1"))).singleElement().satisfies(c -> {
            assertThat(c.field()).isEqualTo("Credit client");
            assertThat(c.newValue()).isEqualTo("City Express Services");
            assertThat(c.source()).isEqualTo("ASSIGN_CUSTOMER");
        });
        assertThat(service.names(CREDIT)).extracting(Name::consigner).containsExactly("SCHINDLER");
        // Again: nothing is left to change.
        assertThat(service.assign(CREDIT, List.of(new Assignment("CITY EXPRESS", city))).get(0).shipments()).isZero();
    }

    @Test
    void refusesACustomerThatIsNotTheCompanysBusinessCustomerAndSavesNothing() {
        for (UUID bad : List.of(customer(other, "BUSINESS", "X"), customer(company, "INDIVIDUAL", "Y"), UUID.randomUUID())) {
            assertThatThrownBy(() -> service.assign(CREDIT, List.of(new Assignment("CITY EXPRESS", city), new Assignment("SCHINDLER", bad))))
                    .isInstanceOf(BusinessRuleException.class);
        }
        assertThatThrownBy(() -> service.assign(CREDIT, List.of(new Assignment("CITY EXPRESS", city), new Assignment("city express", city))))
                .hasMessageContaining("twice");
        assertThatThrownBy(() -> service.assign(CREDIT, List.of())).isInstanceOf(BusinessRuleException.class);
        assertThat(row("1").get("business_customer_id")).isNull();
    }

    @Test
    void onlyTheCompanyAdmin() {
        signIn(Roles.BRANCH_MANAGER);
        assertThatThrownBy(() -> service.names(CREDIT)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.assign(CREDIT, List.of(new Assignment("CITY EXPRESS", city))))
                .isInstanceOf(AccessDeniedException.class);
    }

    private void signIn(String role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), company, "a@x.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    private Map<String, Object> row(String number) {
        return jdbc.queryForMap("select * from shipments where id = ?", (Object) bytes(ids.get(number)));
    }

    private void mode(UUID id, String code, boolean credit) {
        insert("master_payment_modes", Map.of("id", bytes(id), "company_id", bytes(company), "code", code, "name", code,
                "requires_credit_account", credit));
    }

    private UUID customer(UUID of, String type, String name) {
        UUID id = UUID.randomUUID();
        insert("customers", Map.of("id", bytes(id), "company_id", bytes(of), "customer_code", "C" + id.toString().substring(0, 8),
                "customer_type", type, "status", "ACTIVE", "company_name", name));
        return id;
    }

    private void shipment(UUID of, String number, String sender, UUID mode, UUID customer, String legacy, LocalDate day) {
        UUID id = UUID.randomUUID();
        ids.put(number, id);
        Map<String, Object> v = new HashMap<>(Map.of("id", bytes(id), "company_id", bytes(of), "shipment_number", number,
                "tracking_number", number, "status", "DELIVERED", "booking_date", day, "actual_weight", 1, "chargeable_weight", 1,
                "number_of_packages", 1));
        v.put("sender_name", sender);
        v.put("payment_mode_id", bytes(mode));
        v.put("business_customer_id", customer == null ? null : bytes(customer));
        v.put("legacy_order_id", legacy);
        insert("shipments", v);
    }

    /** The given columns, and any value for the others that must have one. */
    private void insert(String table, Map<String, Object> values) {
        Map<String, Object> v = new LinkedHashMap<>();
        for (Map<String, Object> c : jdbc.queryForList("select column_name as c, data_type as t from information_schema.columns "
                + "where table_schema = database() and table_name = ? and is_nullable = 'NO' and column_default is null "
                + "and extra not like '%GENERATED%'", table)) {
            v.put((String) c.get("c"), switch (String.valueOf(c.get("t"))) {
                case "binary" -> bytes(UUID.randomUUID());
                case "datetime", "timestamp", "date" -> java.sql.Timestamp.from(java.time.Instant.now());
                case "varchar", "char", "text", "enum" -> "X";
                default -> 0;
            });
        }
        v.putAll(values);
        jdbc.update("insert into " + table + " (" + String.join(",", v.keySet()) + ") values ("
                + v.keySet().stream().map(k -> "?").collect(Collectors.joining(",")) + ")", v.values().toArray());
    }

    private static byte[] bytes(UUID u) {
        return java.nio.ByteBuffer.allocate(16).putLong(u.getMostSignificantBits()).putLong(u.getLeastSignificantBits()).array();
    }
}
