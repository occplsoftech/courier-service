package com.courier.modules.pickup.domain;

import com.courier.CourierApplication;
import com.courier.modules.shipment.domain.PortalPickupPort;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The lookup of a customer pickup that still waits for its shipment, against a real MySQL with the whole context up.
 * Runs only when a datasource is given ({@code -Dspring.datasource.url=...}); rolled back afterwards.
 */
@SpringBootTest(classes = CourierApplication.class)
@Transactional
@EnabledIfSystemProperty(named = "spring.datasource.url", matches = ".+")
class PickupAwaitingShipmentIT {

    @Autowired private PickupRequestRepository pickups;
    @Autowired private PortalPickupPort portalPickups;
    @Autowired private JdbcTemplate jdbc;

    private final UUID company = UUID.randomUUID();

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void findsOnlyOpenPickupsWithoutAShipment() {
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        CompanyContext.setCompanyId(company);
        UUID open = pickup("PU-1", "OCC1", PickupStatus.REQUESTED, null);
        pickup("PU-2", "OCC2", PickupStatus.CANCELLED, null);
        pickup("PU-3", "OCC3", PickupStatus.REQUESTED, UUID.randomUUID());
        pickups.flush();

        assertThat(pickups.findIdsAwaitingShipment(company, "OCC1")).containsExactly(open);
        assertThat(pickups.findIdsAwaitingShipment(company, "PU-1")).containsExactly(open);
        assertThat(pickups.findIdsAwaitingShipment(company, "OCC2")).isEmpty();
        assertThat(pickups.findIdsAwaitingShipment(company, "OCC3")).isEmpty();
        assertThat(pickups.findIdsAwaitingShipment(UUID.randomUUID(), "OCC1")).isEmpty();
        assertThat(pickups.findByIdForUpdate(open, company)).isPresent();

        // No portal booking behind this pickup: nothing is issued, and the reason is told.
        assertThat(portalPickups.issueAt(company, "OCC1", UUID.randomUUID()).orElseThrow().reason()).contains("branch has to book");
    }

    private UUID pickup(String no, String shipmentNo, PickupStatus status, UUID shipmentId) {
        PickupRequest p = PickupRequest.builder().pickupNo(no).shipmentNo(shipmentNo).status(status).contactName("Asha")
                .contactMobile("9876500001").addressLine("1 Main Road").pincode("413102").build();
        p.setCompanyId(company);
        p.setShipmentId(shipmentId);
        return pickups.save(p).getId();
    }
}
