package com.courier.modules.customerbilling.application;

import com.courier.CourierApplication;
import com.courier.modules.customerpricing.application.ZoneRateService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.RateNotFoundException;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Bookings without a rate (V302) against a real MySQL: left off the customer's invoice and counted apart.
 * Runs only when a datasource is given ({@code -Dspring.datasource.url=...}); rolled back afterwards.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class RatePendingIT {

    @Autowired private CustomerInvoiceGenerator generator;
    @Autowired private ZoneRateService zoneRates;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private com.courier.modules.customerpricing.application.BusinessCustomerDashboardService dashboard;
    @Autowired private com.courier.modules.shipment.application.report.StaffMisReportService reports;
    @Autowired private org.springframework.transaction.PlatformTransactionManager transactions;

    private final UUID company = UUID.randomUUID();
    private final UUID customer = UUID.randomUUID();

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void seedCustomer() {
        CompanyContext.setCompanyId(company);
        AuthenticatedUser admin = new AuthenticatedUser(UUID.randomUUID(), company, "a@x.test", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, admin.authorities()));
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        insert("customers", Map.of("id", bytes(customer), "company_id", bytes(company), "customer_code", "C-1",
                "customer_type", "BUSINESS", "status", "ACTIVE", "use_business_rates", true));
    }

    @Test
    void aBookingWithoutARateIsNotInvoicedUntilItIsPriced() {
        seedCustomer();
        shipment("S-PRICED", false);
        shipment("S-WAITING", true);
        LocalDate today = LocalDate.now().plusDays(1);

        assertThat(generator.unbilled(customer, today)).extracting(CustomerInvoiceGenerator.Unbilled::shipmentNumber)
                .containsExactly("S-PRICED");
        assertThat(generator.ratePending(customer, null, today)).isEqualTo(1);
        assertThat(generator.ratePending(customer, today.plusDays(1), today.plusDays(2))).isZero();

        jdbc.update("update shipments set rate_pending = false where shipment_number = 'S-WAITING'");
        assertThat(generator.unbilled(customer, today)).hasSize(2);
        assertThat(generator.ratePending(customer, null, today)).isZero();
    }

    /** Old software: billed by its booking date (not the import day); without an amount it waits like a booking without a rate. */
    @Test
    void anOldSoftwareShipmentIsBilledByItsBookingDateOnceItHasAnAmount() {
        seedCustomer();
        LocalDate booked = LocalDate.now().minusMonths(2);
        old("OLD-PRICED", booked, 50);
        old("OLD-ZERO", booked, 0);

        assertThat(generator.unbilled(customer, booked, booked)).singleElement().satisfies(u -> {
            assertThat(u.shipmentNumber()).isEqualTo("OLD-PRICED");
            assertThat(u.bookingDate()).isEqualTo(booked);
            assertThat(u.amount()).isEqualByComparingTo("50");
        });
        assertThat(generator.ratePending(customer, booked, booked)).isEqualTo(1);
        assertThat(generator.unbilled(customer, booked.plusDays(1), LocalDate.now().plusDays(1))).isEmpty();
        assertThat(generator.ratePending(customer, booked.plusDays(1), LocalDate.now().plusDays(1))).isZero();

        var filter = new com.courier.modules.shipment.application.report.StaffMisReportService.Filter(booked, booked, null, customer, false);
        var unbilled = com.courier.modules.shipment.application.report.StaffMisReportService.Report.UNBILLED;
        assertThat(reports.page(unbilled, filter, 0, 50).rows()).extracting(r -> r.get("awb") + " " + r.get("ratePending"))
                .containsExactly("OLD-PRICED false", "OLD-ZERO true");
        assertThat(reports.billable(filter)).singleElement().satisfies(b -> assertThat(b.bookedOn()).isEqualTo(booked));

        // The dashboard counts both for the customer.
        assertThat(dashboard.overview().customers()).singleElement().satisfies(c -> {
            assertThat(c.bookingsTotal()).isEqualTo(2);
            assertThat(c.businessAmount()).isEqualByComparingTo("50");
        });

        jdbc.update("update shipment_charges set net_amount = 80 where net_amount = 0 and company_id = ?", (Object) bytes(company));
        assertThat(generator.unbilled(customer, booked, booked)).hasSize(2);
        assertThat(generator.ratePending(customer, booked, booked)).isZero();
    }

    /** Booked on the 10th, typed in today: on the invoice, and in the period, of the 10th. */
    @Test
    void aBookingIsBilledByItsBookingDateNotTheDayItWasEntered() {
        seedCustomer();
        LocalDate booked = LocalDate.now().minusMonths(2);
        shipment("S-LATE", false);
        shipment("S-TODAY", false);
        jdbc.update("update shipments set booking_date = ? where shipment_number = 'S-LATE'", booked);

        assertThat(generator.unbilled(customer, booked, booked)).singleElement().satisfies(u -> {
            assertThat(u.shipmentNumber()).isEqualTo("S-LATE");
            assertThat(u.bookingDate()).isEqualTo(booked);
        });
        assertThat(generator.unbilled(customer, booked.plusDays(1), LocalDate.now().plusDays(1)))
                .extracting(CustomerInvoiceGenerator.Unbilled::shipmentNumber).containsExactly("S-TODAY");
        assertThat(generator.unbilled(customer, LocalDate.now().plusDays(1)))
                .extracting(CustomerInvoiceGenerator.Unbilled::shipmentNumber).containsExactly("S-LATE", "S-TODAY");

        var filter = new com.courier.modules.shipment.application.report.StaffMisReportService.Filter(booked, booked, null, customer, false);
        assertThat(reports.billable(filter)).singleElement().satisfies(b -> assertThat(b.bookedOn()).isEqualTo(booked));
    }

    /** A recalculated proforma is raised again with the same shipments, also when one's booking date was moved past its period. */
    @Test
    void chosenShipmentsStayOnTheirInvoiceWhateverTheirBookingDate() {
        seedCustomer();
        LocalDate booked = LocalDate.now().minusMonths(2);
        old("IN-PERIOD", booked, 50);
        old("MOVED", booked.plusDays(9), 70);
        Set<UUID> both = generator.unbilled(customer, LocalDate.now()).stream()
                .map(CustomerInvoiceGenerator.Unbilled::shipmentId).collect(Collectors.toSet());

        var invoice = generator.generate(customer, booked, com.courier.modules.customerbilling.domain.InvoiceSource.MANUAL, both, null);
        assertThat(invoice).hasValueSatisfying(i -> {
            assertThat(i.getShipmentsCount()).isEqualTo(2);
            assertThat(i.getPeriodTo()).isEqualTo(booked);
        });
    }

    /** Entered today with Booking Date two days ago ("Quick Booking"): billed, and printed, on the Booking Date. */
    @Test
    void aBookingIsBilledOnItsBookingDateNotTheDayItWasEntered() {
        seedCustomer();
        LocalDate booked = LocalDate.now().minusDays(2);
        insert("shipments", Map.of("company_id", bytes(company), "business_customer_id", bytes(customer),
                "shipment_number", "QB-1", "tracking_number", "QB-1", "status", "BOOKED", "booking_date", booked,
                "actual_weight", 1, "chargeable_weight", 1, "number_of_packages", 1));

        assertThat(generator.unbilled(customer, booked, booked)).singleElement()
                .satisfies(u -> assertThat(u.bookingDate()).isEqualTo(booked));
        assertThat(generator.unbilled(customer, booked.plusDays(1), LocalDate.now().plusDays(1))).isEmpty();
    }

    /** The booking rounded 4,731.80 to 4,730: the row shows the freight alone, whatever the booking's rounding. */
    @Test
    void aBookingsRoundingIsReadAndLeftOutOfTheRow() {
        seedCustomer();
        LocalDate booked = LocalDate.now().minusMonths(2);
        old("ROUNDED", booked, 4730);
        jdbc.update("update shipment_charges set freight = 4010, gst_amount = 721.80, round_off = -1.80 where company_id = ?",
                (Object) bytes(company));

        assertThat(generator.unbilled(customer, booked, booked)).singleElement().satisfies(u -> {
            assertThat(u.amount()).isEqualByComparingTo("4731.80");
            assertThat(u.taxable()).isEqualByComparingTo("4010.00");
        });
    }

    /** 278349: 50 kg on the scale, charged on 61: the invoice shows 61. A Fixed slab's upper weight still goes first (V309). */
    @Test
    void theInvoiceShowsTheWeightTheBookingWasChargedOn() {
        seedCustomer();
        LocalDate booked = LocalDate.now().minusMonths(2);
        old("BY-VOLUME", booked, 3010);
        old("FIXED-SLAB", booked, 200);
        jdbc.update("update shipments set actual_weight = 50, chargeable_weight = 61 where shipment_number = 'BY-VOLUME'");
        jdbc.update("update shipments set actual_weight = 9.4, chargeable_weight = 10 where shipment_number = 'FIXED-SLAB'");
        jdbc.update("update shipment_charges set billing_weight = 20 where net_amount = 200 and company_id = ?", (Object) bytes(company));

        assertThat(generator.unbilled(customer, booked, booked)).extracting(u -> u.shipmentNumber() + " " + u.weight())
                .containsExactlyInAnyOrder("BY-VOLUME 61.000", "FIXED-SLAB 20.000");

        var invoice = generator.generate(customer, booked, com.courier.modules.customerbilling.domain.InvoiceSource.MANUAL).orElseThrow();
        assertThat(invoice.getTotalWeight()).isEqualByComparingTo("81");
    }

    private void old(String number, LocalDate booked, int net) {
        UUID id = UUID.randomUUID();
        Map<String, Object> v = new LinkedHashMap<>(Map.of("actual_weight", 1, "chargeable_weight", 1, "number_of_packages", 1));
        v.putAll(Map.of("id", bytes(id), "company_id", bytes(company), "business_customer_id", bytes(customer),
                "shipment_number", number, "tracking_number", number, "legacy_order_id", number, "status", "DELIVERED",
                "booking_date", booked));
        insert("shipments", v);
        insert("shipment_charges", Map.of("company_id", bytes(company), "shipment_id", bytes(id), "net_amount", net));
    }

    /** The booking goes on after a zone answers "no rate": the refusal must not doom the booking's own transaction. */
    @Test
    void aMissingZoneRateDoesNotRollBackTheBooking() {
        seedCustomer();
        UUID zone = UUID.randomUUID();
        UUID district = UUID.randomUUID();
        insert("master_districts", Map.of("id", bytes(district), "company_id", bytes(com.courier.modules.master.domain.GlobalMasters.PLATFORM_COMPANY_ID), "status", "ACTIVE"));
        insert("customer_pricing_zones", Map.of("id", bytes(zone), "company_id", bytes(company), "customer_id", bytes(customer),
                "zone_name", "Z", "status", "ACTIVE"));
        insert("customer_zone_locations", Map.of("company_id", bytes(company), "customer_id", bytes(customer),
                "zone_id", bytes(zone), "district_id", bytes(district)));

        assertThat(doomed()).as("before the refusal").isFalse();
        assertThatThrownBy(() -> zoneRates.calculate(new ZoneRateService.QuoteCommand(customer, district, null, BigDecimal.ONE,
                null, false, null, null, 1))).isInstanceOf(RateNotFoundException.class);

        assertThat(doomed()).as("after the refusal").isFalse();
    }

    private boolean doomed() {
        return transactions.getTransaction(null).isRollbackOnly();
    }

    private void shipment(String number, boolean waiting) {
        insert("shipments", Map.of("company_id", bytes(company), "business_customer_id", bytes(customer),
                "shipment_number", number, "tracking_number", number, "status", "BOOKED", "rate_pending", waiting,
                "actual_weight", 1, "chargeable_weight", 1, "number_of_packages", 1));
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
