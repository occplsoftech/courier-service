package com.courier.modules.shipment.application;

import com.courier.CourierApplication;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The Activity queries for failed deliveries against a real MySQL. Runs only when a datasource is given, e.g.
 * {@code mvn -Dtest=ShipmentActivityIT -Dspring.datasource.url=jdbc:mysql://127.0.0.1:3407/db ... test}. Rolled back.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class ShipmentActivityIT {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EntityManager em;

    private final UUID company = UUID.randomUUID();
    private final UUID shipment = UUID.randomUUID();

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 1");
    }

    private static byte[] b(UUID id) {
        return TimeOrderedUuid.toBytes(id);
    }

    private static Timestamp t(String at) {
        return Timestamp.from(Instant.parse(at));
    }

    private UUID user(String first) {
        UUID id = UUID.randomUUID();
        String key = "u" + id.toString().substring(0, 8);
        jdbc.update("INSERT INTO users (id, company_id, username, email, password_hash, status, first_name, last_name, created_at, updated_at) "
                + "VALUES (?,?,?,?,'x','ACTIVE',?,'',NOW(6),NOW(6))", b(id), b(company), key, key + "@example.com", first);
        return id;
    }

    private void history(String at, String status, String previous, String remarks, UUID by) {
        jdbc.update("INSERT INTO shipment_status_history (id, company_id, shipment_id, status, previous_status, remarks, changed_by, "
                + "changed_at, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,NOW(6),NOW(6))", b(UUID.randomUUID()), b(company),
                b(shipment), status, previous, remarks, b(by), t(at));
    }

    private void request(String at, UUID by, UUID entity, UUID ofCompany, String endpoint, String status, String error) {
        jdbc.update("INSERT INTO activity_logs (id, company_id, user_id, username, module, action, entity_type, entity_id, new_value, "
                + "ip_address, browser, os, request_method, api_endpoint, status, error_message, occurred_at, created_at, updated_at) "
                + "VALUES (?,?,?,'x','Shipment Movement','CREATE','Shipment Movement',?,'{\"reason\":\"PREMISES_CLOSED\"}','42.1.1.1',"
                + "'Unknown','Unknown','POST',?,?,?,?,NOW(6),NOW(6))", b(UUID.randomUUID()), b(ofCompany), b(by), entity.toString(),
                endpoint, status, error, t(at));
    }

    @Test
    void rejectedTriesAndOfficeEntries() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        UUID rider = user("Saurabh");
        UUID office = user("Office");
        String undelivered = "/api/v1/shipment-movement/{shipmentId}/undelivered";
        history("2026-12-19T06:18:00Z", "OUT_FOR_DELIVERY", "IN_SCAN", "DRS D-1", office);
        jdbc.update("INSERT INTO audit_logs (id, company_id, action, entity_type, entity_id, details, success, occurred_at, "
                + "created_at, updated_at) "
                + "VALUES (?,?,'SHIPMENT_OUT_FOR_DELIVERY_ASSIGNED','Shipment',?,?,1,?,NOW(6),NOW(6))", b(UUID.randomUUID()), b(company), b(shipment),
                "{\"deliveryUserId\":\"" + rider + "\"}", t("2026-12-19T06:18:01Z"));
        request("2026-12-21T05:22:25Z", rider, shipment, company, undelivered, "FAILURE", "Take at least one photo.");
        history("2026-12-21T05:55:15Z", "IN_SCAN", "OUT_FOR_DELIVERY", "Delivery attempt 1 failed: On hold (CLOSED)", office);
        history("2026-12-21T06:00:00Z", "IN_SCAN", "OUT_FOR_DELIVERY", "Delivery attempt 2 failed: On hold", rider);
        // none of these belong on the list
        request("2026-12-21T05:55:15Z", office, shipment, company, undelivered, "SUCCESS", null);
        request("2026-12-21T05:56:00Z", rider, shipment, company, "/api/v1/shipment-movement/{shipmentId}/undo-delivery", "FAILURE", "no");
        request("2026-12-21T05:57:00Z", rider, UUID.randomUUID(), company, undelivered, "FAILURE", "other shipment");
        request("2026-12-21T05:58:00Z", rider, shipment, UUID.randomUUID(), undelivered, "FAILURE", "other company");

        CompanyContext.setCompanyId(company);
        Shipment s = mock(Shipment.class);
        when(s.getId()).thenReturn(shipment);
        when(s.getShipmentNumber()).thenReturn("S1");
        ShipmentService shipments = mock(ShipmentService.class);
        when(shipments.getById(shipment)).thenReturn(s);
        ShipmentActivityService service = new ShipmentActivityService(shipments, new ObjectMapper(), mock(ShipmentChangeLog.class));
        ReflectionTestUtils.setField(service, "em", em);

        List<ShipmentActivityService.Activity> list = service.activity(shipment);
        assertThat(list).extracting(a -> a.user() + " | " + a.title() + " | " + a.details()).containsExactly(
                "Office | Out for delivery | Rider: Saurabh",
                "Saurabh | Failed delivery not saved: Premises closed | Rejected: Take at least one photo.",
                "Office | Received (in-scan) | Delivery attempt 1 failed: On hold (CLOSED) · Entered by office for rider Saurabh",
                "Saurabh | Received (in-scan) | Delivery attempt 2 failed: On hold");
        assertThat(list.get(1).device()).isEqualTo("App (not a web browser) · IP 42.1.1.1");
        assertThat(list.get(1).at()).isEqualTo(Instant.parse("2026-12-21T05:22:25Z"));
    }
}
