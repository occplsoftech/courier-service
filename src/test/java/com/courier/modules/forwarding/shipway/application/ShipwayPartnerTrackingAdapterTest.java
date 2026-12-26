package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.forwarding.shipway.domain.ShipwayTracking;
import com.courier.modules.forwarding.shipway.domain.ShipwayTrackingRepository;
import com.courier.modules.shipment.domain.PartnerTracking;
import com.courier.modules.shipment.domain.ShipmentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShipwayPartnerTrackingAdapterTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID SHIPMENT = UUID.randomUUID();

    private final ShipwayTrackingRepository repository = mock(ShipwayTrackingRepository.class);
    private final ShipwayPartnerTrackingAdapter adapter = new ShipwayPartnerTrackingAdapter(repository);
    private final ShipwayTracking row = new ShipwayTracking();

    @BeforeEach
    void setUp() {
        row.setAwb("500");
        row.setCourier("Trackon");
        row.setRegisteredAt(Instant.parse("2026-12-23T06:00:00Z"));
        row.setStatusCode("INT");
        row.setStatusText("In Transit");
        row.setStatusAt("2026-12-23 21:10:00");
        row.setLocation("NASHIK HUB");
        row.setScans("[{\"time\":\"2026-12-23 21:10:00\",\"location\":\"NASHIK HUB\",\"status\":\"Arrived\"},"
                + "{\"time\":\"yesterday\",\"location\":null,\"status\":\"Booked\"}]");
        when(repository.findByShipmentIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(row));
    }

    private Optional<PartnerTracking> find(ShipmentStatus status) {
        return adapter.forShipment(COMPANY, SHIPMENT, status);
    }

    @Test
    void theCourierHasIt() {
        PartnerTracking p = find(ShipmentStatus.OUT_FOR_DELIVERY).orElseThrow();
        assertThat(p.withCourier()).isTrue();
        assertThat(p.statusAt()).isEqualTo("2026-12-23T15:40:00Z");
        assertThat(p.scans()).containsExactly(new PartnerTracking.Scan("2026-12-23T15:40:00Z", "NASHIK HUB", "Arrived"),
                new PartnerTracking.Scan("yesterday", null, "Booked"));
    }

    @Test
    void noInformationYetAndAnotherParcelsStatusAreNotShown() {
        row.setStatusCode("NFI");
        assertThat(find(ShipmentStatus.OUT_FOR_DELIVERY).orElseThrow().status()).isNull();
        row.setStatusCode("DEL");
        row.setPushError("Shipway reports AWB 999, not 500; not applied.");
        assertThat(find(ShipmentStatus.OUT_FOR_DELIVERY).orElseThrow().status()).isNull();
    }

    @Test
    void hiddenWhenNotSentOrTakenBack() {
        row.setStoppedReason("NO_COURIER");
        assertThat(find(ShipmentStatus.IN_SCAN)).isEmpty();
        row.setStoppedReason("STAFF_UPDATED");
        assertThat(find(ShipmentStatus.IN_SCAN)).isEmpty();
        assertThat(find(ShipmentStatus.DELIVERED)).isPresent();
        row.setStoppedReason(null);
        row.setRegisteredAt(null);
        assertThat(find(ShipmentStatus.OUT_FOR_DELIVERY)).isEmpty();
    }

    @Test
    void theCourierAndItsNumberAreNeverGiven() throws Exception {
        row.setAwb("500123456789");
        row.setTrackingUrl("https://trackon.in/500123456789");
        String json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(find(ShipmentStatus.OUT_FOR_DELIVERY).orElseThrow());
        assertThat(json).doesNotContainIgnoringCase("trackon").doesNotContain("500123456789").contains("NASHIK HUB");
    }
}
