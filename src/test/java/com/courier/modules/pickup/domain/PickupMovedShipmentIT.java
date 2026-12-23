package com.courier.modules.pickup.domain;

import com.courier.CourierApplication;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The pickup list and its counts go by where the shipment is, against a real MySQL.
 * Runs only when a datasource is given ({@code -Dspring.datasource.url=...}); rolled back afterwards.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class PickupMovedShipmentIT {

    @Autowired private PickupRequestRepository pickups;
    @Autowired private JdbcTemplate jdbc;

    private final UUID company = UUID.randomUUID();

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void listAndCountsAgree() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        CompanyContext.setCompanyId(company);
        pickup("NONE", PickupStatus.REQUESTED, null);
        pickup("BOOKED", PickupStatus.REQUESTED, ShipmentStatus.BOOKED);
        pickup("OUTSCAN", PickupStatus.REQUESTED, ShipmentStatus.MANIFEST_CREATED);
        pickup("DELIVERED", PickupStatus.REQUESTED, ShipmentStatus.DELIVERED);
        pickup("CANCELLED", PickupStatus.REQUESTED, ShipmentStatus.CANCELLED);
        pickup("PARTNER", PickupStatus.ASSIGNED, ShipmentStatus.DELIVERED);
        pickup("DONE", PickupStatus.BOOKED, ShipmentStatus.BOOKED);
        pickups.flush();

        assertThat(numbers(null)).hasSize(7);
        assertThat(numbers(PickupStatus.REQUESTED)).containsExactlyInAnyOrder("NONE", "BOOKED");
        assertThat(numbers(PickupStatus.BOOKED)).containsExactlyInAnyOrder("OUTSCAN", "DELIVERED", "DONE");
        assertThat(numbers(PickupStatus.CANCELLED)).containsExactly("CANCELLED");
        assertThat(numbers(PickupStatus.ASSIGNED)).containsExactly("PARTNER");

        Map<PickupStatus, Long> counts = pickups.countByStatus(company, null, null).stream().collect(Collectors.toMap(
                r -> ((PickupStatus) r[0]).shownAs((ShipmentStatus) r[1]), r -> (Long) r[2], Long::sum));
        for (PickupStatus s : PickupStatus.values()) {
            assertThat(counts.getOrDefault(s, 0L)).as(s.name()).isEqualTo(numbers(s).size());
        }
    }

    private List<String> numbers(PickupStatus status) {
        var page = pickups.search(company, status, null, null, null, PageRequest.of(0, 1));
        var all = pickups.search(company, status, null, null, null, PageRequest.of(0, 50)).map(PickupRequest::getPickupNo).getContent();
        assertThat(page.getTotalElements()).isEqualTo(all.size());
        return all;
    }

    private void pickup(String no, PickupStatus status, ShipmentStatus shipment) {
        UUID shipmentId = shipment == null ? null : UUID.randomUUID();
        if (shipment != null) {
            insertShipment(shipmentId, no, shipment);
        }
        pickups.save(PickupRequest.builder().pickupNo(no).status(status).contactName("A").contactMobile("9999999999")
                .addressLine("x").pincode("411001").shipmentId(shipmentId).build());
    }

    /** Only the columns that must have a value, whatever they are: the queries read id, company and status. */
    private void insertShipment(UUID id, String no, ShipmentStatus status) {
        List<Map<String, Object>> cols = jdbc.queryForList("select column_name as c, data_type as t from information_schema.columns "
                + "where table_schema = database() and table_name = 'shipments' and is_nullable = 'NO' and column_default is null "
                + "and extra not like '%GENERATED%'");
        java.util.LinkedHashMap<String, Object> v = new java.util.LinkedHashMap<>();
        for (Map<String, Object> c : cols) {
            v.put((String) c.get("c"), switch (String.valueOf(c.get("t"))) {
                case "binary" -> bytes(UUID.randomUUID());
                case "datetime", "timestamp", "date" -> java.sql.Timestamp.from(java.time.Instant.now());
                case "varchar", "char", "text", "enum" -> "X";
                default -> 1; // weights must be above zero
            });
        }
        v.put("id", bytes(id));
        v.put("company_id", bytes(company));
        v.put("shipment_number", no);
        v.put("tracking_number", no);
        v.put("status", status.name());
        jdbc.update("insert into shipments (" + String.join(",", v.keySet()) + ") values ("
                + v.keySet().stream().map(k -> "?").collect(Collectors.joining(",")) + ")", v.values().toArray());
    }

    private static byte[] bytes(UUID u) {
        return java.nio.ByteBuffer.allocate(16).putLong(u.getMostSignificantBits()).putLong(u.getLeastSignificantBits()).array();
    }
}
