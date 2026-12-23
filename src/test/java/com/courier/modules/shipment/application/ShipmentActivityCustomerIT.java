package com.courier.modules.shipment.application;

import com.courier.CourierApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Activity list names a portal login's business customer, against a real MySQL.
 * Runs only when a datasource is given ({@code -Dspring.datasource.url=...}); rolled back afterwards.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class ShipmentActivityCustomerIT {

    @Autowired private ShipmentActivityService service;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void portalLoginIsNamedByItsCustomer() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        UUID company = UUID.randomUUID();
        UUID firm = UUID.randomUUID(), person = UUID.randomUUID();
        insert("customers", Map.of("id", bytes(firm), "company_id", bytes(company), "customer_code", "C-1", "company_name", "HK Data Services"));
        insert("customers", Map.of("id", bytes(person), "company_id", bytes(company), "customer_code", "C-2", "first_name", "Ravi", "last_name", "Patil"));
        String firmLogin = user(company, firm, "a@x.test"), personLogin = user(company, person, "b@x.test"), clerk = user(company, null, "c@x.test");

        ShipmentActivityService target = AopTestUtils.getTargetObject(service);
        assertThat(target.customerNames(List.of(firmLogin, personLogin, clerk)))
                .containsOnly(Map.entry(firmLogin, "HK Data Services (C-1)"), Map.entry(personLogin, "Ravi Patil (C-2)"));
    }

    private String user(UUID company, UUID customer, String email) {
        UUID id = UUID.randomUUID();
        Map<String, Object> v = new LinkedHashMap<>(Map.of("id", bytes(id), "company_id", bytes(company), "email", email));
        if (customer != null) {
            v.put("customer_id", bytes(customer));
        }
        insert("users", v);
        return id.toString().replace("-", "").toUpperCase(java.util.Locale.ROOT);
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
