package com.courier.modules.forwarding.shipway.domain;

import com.courier.CourierApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ShipwayTrackingRepository#report} and {@link ShipwayTrackingRepository#reportTotals} against a real MySQL.
 *
 * <p>Needs a reachable MySQL, so Surefire's default pattern does not run it: {@code mvn -Dtest=ShipwayReportIT test}.
 * Runs in a transaction that is rolled back.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
class ShipwayReportIT {

    private static final Instant FROM = Instant.parse("2026-12-14T18:30:00Z");
    private static final Instant TO = Instant.parse("2026-12-16T18:30:00Z");

    @Autowired
    private ShipwayTrackingRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void reportFiltersByWindowSearchStateAndOutcome() {
        UUID company = UUID.randomUUID();
        Instant t0 = Instant.parse("2026-12-15T06:00:00Z");
        String waiting = row(company, "706696", "1737738525", "DRS000704", t0, null, null, "NONE", null);
        String error = row(company, "708949", "P5001193727", "DRS000691", t0.plusSeconds(60), null, "Shipway sent an empty answer.",
                "NONE", null);
        String tracking = row(company, "749125", "21177982663", "DRS000680", t0.plusSeconds(120), t0, null, "NONE", null);
        String delivered = row(company, "749126", "21177981016", "DRS000680", t0.plusSeconds(180), t0, null, "DELIVERED", "DELIVERED");
        row(company, "OLD1", "X1", "DRS000001", Instant.parse("2026-12-01T06:00:00Z"), null, null, "NONE", null);
        row(UUID.randomUUID(), "OTHER", "X2", "DRS000704", t0, null, null, "NONE", null);

        var all = repository.report(company, FROM, TO, null, null, null, PageRequest.of(0, 10));
        assertThat(all.getContent()).extracting(ShipwayTracking::getOrderId).containsExactly(delivered, tracking, error, waiting);
        assertThat(all.getTotalElements()).isEqualTo(4);

        assertThat(repository.report(company, FROM, TO, "DRS000680", null, null, PageRequest.of(0, 10)).getContent())
                .extracting(ShipwayTracking::getOrderId).containsExactly(delivered, tracking);
        assertThat(repository.report(company, FROM, TO, "P500", null, null, PageRequest.of(0, 10)).getContent())
                .extracting(ShipwayTracking::getOrderId).containsExactly(error);
        assertThat(repository.report(company, FROM, TO, null, null, "WAITING", PageRequest.of(0, 10)).getContent())
                .extracting(ShipwayTracking::getOrderId).containsExactly(waiting);
        assertThat(repository.report(company, FROM, TO, null, null, "ERROR", PageRequest.of(0, 10)).getContent())
                .extracting(ShipwayTracking::getOrderId).containsExactly(error);
        assertThat(repository.report(company, FROM, TO, null, null, "TRACKING", PageRequest.of(0, 10)).getContent())
                .extracting(ShipwayTracking::getOrderId).containsExactly(tracking);
        assertThat(repository.report(company, FROM, TO, null, null, "STOPPED", PageRequest.of(0, 10)).getContent())
                .extracting(ShipwayTracking::getOrderId).containsExactly(delivered);
        assertThat(repository.report(company, FROM, TO, null, ShipwayOutcome.DELIVERED, null, PageRequest.of(0, 10)).getContent())
                .extracting(ShipwayTracking::getOrderId).containsExactly(delivered);

        assertThat(repository.reportTotals(company, FROM, TO, null)).isEqualTo(new ShipwayReportTotals(4, 2, 1, 1, 0, 0));
        assertThat(repository.reportTotals(company, FROM, TO, "nothing")).isEqualTo(new ShipwayReportTotals(0, 0, 0, 0, 0, 0));
    }

    private String row(UUID company, String orderId, String awb, String drs, Instant created, Instant registered, String error,
                       String outcome, String stopped) {
        jdbc.update("INSERT INTO shipway_tracking (id, company_id, shipment_id, awb, carrier_id, order_id, courier, drs_number, "
                + "registered_at, push_error, outcome, stopped_reason, created_at, updated_at) VALUES (?,?,?,?,1,?,'Bluedart',?,?,?,?,?,?,?)",
                bytes(UUID.randomUUID()), bytes(company), bytes(UUID.randomUUID()), awb, orderId, drs,
                registered == null ? null : Timestamp.from(registered), error, outcome, stopped, Timestamp.from(created),
                Timestamp.from(created));
        return orderId;
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    @Test
    void theCourierJourneyIsStoredAndReadBack() {
        ShipwayTracking t = new ShipwayTracking();
        UUID company = UUID.randomUUID();
        t.setCompanyId(company);
        t.setShipmentId(UUID.randomUUID());
        t.setAwb("500");
        t.setCarrierId(3);
        t.setOrderId("OC1");
        t.setLocation("NASHIK HUB");
        t.setExpectedOn("2026-12-26");
        t.setTrackingUrl("https://trackon.in/500");
        t.setScans("[{\"time\":\"2026-12-23 21:10:00\",\"location\":\"नाशिक\",\"status\":\"Arrived\"}]");
        repository.saveAndFlush(t);

        var row = jdbc.queryForMap("select location, expected_on, tracking_url, scans from shipway_tracking where order_id = 'OC1' and awb = '500'");
        assertThat(row.get("location")).isEqualTo("NASHIK HUB");
        assertThat(row.get("expected_on")).isEqualTo("2026-12-26");
        assertThat(row.get("tracking_url")).isEqualTo("https://trackon.in/500");
        assertThat((String) row.get("scans")).contains("नाशिक");
    }
}
