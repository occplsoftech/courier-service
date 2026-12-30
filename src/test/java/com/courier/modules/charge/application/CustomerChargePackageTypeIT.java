package com.courier.modules.charge.application;

import com.courier.CourierApplication;
import com.courier.modules.charge.application.BookingChargeService.ChargeRowInput;
import com.courier.modules.charge.application.BookingChargeService.RateInput;
import com.courier.modules.charge.application.BookingChargeService.Settings;
import com.courier.modules.charge.domain.BookingChargeCalc;
import com.courier.modules.charge.domain.BookingChargeCode;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Customer charges per package type (V306) against a real MySQL.
 * Runs only when a datasource is given ({@code -Dspring.datasource.url=...}); rolled back afterwards.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class CustomerChargePackageTypeIT {

    @Autowired private BookingChargeService charges;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager em;

    private final UUID company = UUID.randomUUID();

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void eachPackageTypeKeepsItsOwnCharges() {
        CompanyContext.setCompanyId(company);
        AuthenticatedUser admin = new AuthenticatedUser(UUID.randomUUID(), company, "a@x.test", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(admin, null, admin.authorities()));
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        UUID from = customer("C-1");
        UUID to = customer("C-2");
        UUID air = UUID.randomUUID();
        UUID document = UUID.randomUUID();

        save(from, null, null, "50", "10");
        save(from, air, null, "40", null);
        save(from, air, document, "25", "5");
        charges.saveCustomerRate(from, air, null, BookingChargeCode.INSURANCE, new RateInput(BookingChargeCalc.PERCENT_OF_VALUE,
                new BigDecimal("0.5"), new BigDecimal("200"), true, new BigDecimal("50000"), new BigDecimal("0.3")));
        charges.copyCustomerCharges(from, to);
        em.flush();
        em.clear();

        for (UUID c : List.of(from, to)) {
            assertThat(awb(c, air, document)).isEqualByComparingTo("25");
            assertThat(awb(c, air, UUID.randomUUID())).isEqualByComparingTo("40");
            assertThat(awb(c, UUID.randomUUID(), document)).isEqualByComparingTo("50");
            assertThat(charges.effectiveSettings(c, air, document).fuelPercent()).isEqualByComparingTo("5");
            assertThat(charges.quote(c, air, document, BigDecimal.TEN, BigDecimal.ONE, 1, null, false, new BigDecimal("60000")).lines())
                    .filteredOn(l -> l.code() == BookingChargeCode.INSURANCE).singleElement()
                    .satisfies(l -> assertThat(l.amount()).isEqualByComparingTo("280"));
            assertThat(charges.effectiveSettings(c, air, null).fuelPercent()).isEqualByComparingTo("10");
        }
        assertThat(charges.customerChargeRows()).hasSize(6);
        assertThat(charges.customerChargeRows(from)).hasSize(3).allMatch(r -> from.equals(r.customerId()));

        charges.saveCustomerChargeRow(from, air, document, new ChargeRowInput(Settings.NONE,
                java.util.Collections.singletonMap(BookingChargeCode.AWB, null)));
        em.flush();
        em.clear();
        assertThat(awb(from, air, document)).isEqualByComparingTo("40");
        assertThat(charges.effectiveSettings(from, air, document).fuelPercent()).isEqualByComparingTo("10");
    }

    private void save(UUID customer, UUID service, UUID packageType, String awb, String fuel) {
        charges.saveCustomerRate(customer, service, packageType, BookingChargeCode.AWB,
                new RateInput(BookingChargeCalc.FIXED, new BigDecimal(awb), null, true));
        if (fuel != null) {
            charges.saveCustomerSettings(customer, service, packageType,
                    new Settings(new BigDecimal(fuel), "TOTAL", null, null, null, null, null, null, null, null));
        }
    }

    private BigDecimal awb(UUID customer, UUID service, UUID packageType) {
        return charges.quote(customer, service, packageType, BigDecimal.TEN, BigDecimal.ONE, 1, null, false, null).lines().stream()
                .filter(l -> l.code() == BookingChargeCode.AWB).findFirst().orElseThrow().amount();
    }

    private UUID customer(String code) {
        UUID id = UUID.randomUUID();
        Map<String, Object> v = new LinkedHashMap<>();
        for (Map<String, Object> c : jdbc.queryForList("select column_name as c, data_type as t from information_schema.columns "
                + "where table_schema = database() and table_name = 'customers' and is_nullable = 'NO' and column_default is null "
                + "and extra not like '%GENERATED%'")) {
            v.put((String) c.get("c"), switch (String.valueOf(c.get("t"))) {
                case "binary" -> bytes(UUID.randomUUID());
                case "datetime", "timestamp", "date" -> java.sql.Timestamp.from(java.time.Instant.now());
                case "varchar", "char", "text", "enum" -> "X";
                default -> 0;
            });
        }
        v.putAll(Map.of("id", bytes(id), "company_id", bytes(company), "customer_code", code, "customer_type", "BUSINESS",
                "status", "ACTIVE", "use_business_rates", true));
        jdbc.update("insert into customers (" + String.join(",", v.keySet()) + ") values ("
                + String.join(",", java.util.Collections.nCopies(v.size(), "?")) + ")", v.values().toArray());
        return id;
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
