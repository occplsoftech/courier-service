package com.courier.modules.shipment.application.report;

import com.courier.CourierApplication;
import com.courier.modules.shipment.application.report.StaffMisReportService.Filter;
import com.courier.modules.shipment.application.report.StaffMisReportService.Report;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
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
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The GST of the Account MIS against a real MySQL. Runs only when a datasource is given
 * ({@code -Dspring.datasource.url=...}); rolled back afterwards.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class AccountMisGstIT {

    @Autowired private StaffMisReportService service;
    @Autowired private JdbcTemplate jdbc;

    private final UUID company = UUID.randomUUID();
    private final LocalDate day = LocalDate.of(2026, 12, 1);

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void gstIsTheBookingsElseTheCustomersAndSplitsByState() {
        CompanyContext.setCompanyId(company);
        AuthenticatedUser admin = new AuthenticatedUser(UUID.randomUUID(), company, "a@x.test", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, admin.authorities()));
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        insert("companies", Map.of("id", bytes(company), "company_id", bytes(company), "gst_number", "27ABACA1918P1ZG", "state", "Maharashtra"));
        insert("company_settings_config", Map.of("company_id", bytes(company), "gst_percentage", 0, "customer_gst_percentage", 18));
        UUID delhi = customer("C-DL", Map.of("gst_number", "07AAKCB6169L1Z4", "gst_percentage", 12));
        UUID local = customer("C-MH", Map.of("billing_state", "Maharashtra"));
        UUID named = customer("C-KA", Map.of("billing_state", "Karnataka"));
        UUID exempt = customer("C-0", Map.of("gst_percentage", 0));
        shipment("A-DELHI", delhi, "0", "100", null);      // no GST booked: the customer's own 12%, IGST
        shipment("B-LOCAL", local, "0", "100", null);      // the company's 18%, CGST + SGST
        shipment("C-NAMED", named, "0", "100", null);      // no GSTIN: by the state's name, IGST
        shipment("D-BOOKED", local, "27.36", "180", null); // GST booked: as it is
        shipment("E-EXEMPT", exempt, "0", "100", null);
        shipment("F-WALKIN", null, "0", "100", null);
        shipment("G-OLD", local, "0", "100", 7L);          // old software

        StaffMisReportService.Table table = service.page(Report.ACCOUNT, new Filter(day, day, null, null, false), 0, 50);

        assertThat(table.rows()).extracting(r -> r.get("awb") + " " + r.get("cgst") + " " + r.get("sgst") + " " + r.get("igst")
                + " " + r.get("grandTotal")).containsExactly(
                "A-DELHI 0.00 0.00 12.00 112.00", "B-LOCAL 9.00 9.00 0.00 118.00", "C-NAMED 0.00 0.00 18.00 118.00",
                "D-BOOKED 13.68 13.68 0.00 180.00", "E-EXEMPT 0.00 0.00 0.00 100.00", "F-WALKIN 0.00 0.00 0.00 100.00",
                "G-OLD 0.00 0.00 0.00 100.00");
        assertThat(table.summary().gst()).isEqualByComparingTo("75.36");
        assertThat(table.summary().amount()).isEqualByComparingTo("828.00");
        assertThat(service.values(Report.ACCOUNT, new Filter(day, day, null, null, false), "igst", "").values()).hasSize(3);
        // New Account MIS: the same money, row by row and in total; every heading of both new reports can be filtered.
        Filter all = new Filter(day, day, null, null, false);
        StaffMisReportService.Table fresh = service.page(Report.NEW_ACCOUNT, all, 0, 50);
        assertThat(fresh.summary()).isEqualTo(table.summary());
        assertThat(fresh.rows()).hasSameSizeAs(table.rows());
        for (int i = 0; i < fresh.rows().size(); i++) {
            Map<String, Object> was = table.rows().get(i);
            assertThat(fresh.rows().get(i).entrySet()).filteredOn(e -> was.containsKey(e.getKey()) && !"chargeableWeight".equals(e.getKey()))
                    .hasSizeGreaterThan(25).allSatisfy(e -> assertThat(e.getValue()).as(e.getKey()).isEqualTo(was.get(e.getKey())));
        }
        for (Report r : java.util.List.of(Report.NEW_ACCOUNT, Report.NEW_BOOKING)) {
            for (StaffMisReportService.Column c : StaffMisReportService.columns(r)) {
                if (!"srNo".equals(c.key())) {
                    assertThat(service.values(r, all, c.key(), "").values()).as(r + " " + c.key()).isNotEmpty();
                }
            }
            assertThat(service.export(r, all)).isNotEmpty();
        }
        // The other sheets keep the booked amounts.
        assertThat(service.page(Report.MIS, new Filter(day, day, null, null, false), 0, 50).summary().amount()).isEqualByComparingTo("780.00");
    }

    private UUID customer(String code, Map<String, Object> more) {
        UUID id = UUID.randomUUID();
        Map<String, Object> v = new HashMap<>(Map.of("id", bytes(id), "company_id", bytes(company), "customer_code", code,
                "customer_type", "BUSINESS", "status", "ACTIVE"));
        v.putAll(more);
        insert("customers", v);
        return id;
    }

    private void shipment(String number, UUID customer, String gst, String net, Long legacy) {
        UUID id = UUID.randomUUID();
        Map<String, Object> v = new HashMap<>(Map.of("id", bytes(id), "company_id", bytes(company), "shipment_number", number,
                "tracking_number", number, "status", "BOOKED", "booking_date", day, "actual_weight", 1, "chargeable_weight", 1,
                "number_of_packages", 1));
        v.put("business_customer_id", customer == null ? null : bytes(customer));
        v.put("legacy_order_id", legacy);
        insert("shipments", v);
        insert("shipment_charges", Map.of("company_id", bytes(company), "shipment_id", bytes(id), "gst_amount", new BigDecimal(gst),
                "net_amount", new BigDecimal(net)));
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
