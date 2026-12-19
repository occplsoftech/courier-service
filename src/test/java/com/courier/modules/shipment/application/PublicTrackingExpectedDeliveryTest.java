package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The website shows an expected delivery date only once the shipment has been outscanned (owner, 2026-12-19). */
class PublicTrackingExpectedDeliveryTest {

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final ShipmentStatusHistoryRepository history = mock(ShipmentStatusHistoryRepository.class);

    private PublicTrackingServiceImpl service() {
        return new PublicTrackingServiceImpl(shipments, history,
                mock(com.courier.modules.shipment.domain.ShipmentAssetRepository.class),
                mock(com.courier.modules.pod.domain.PodVerificationRepository.class),
                mock(com.courier.modules.support.domain.TicketRepository.class),
                mock(com.courier.modules.support.domain.TicketCategoryRepository.class),
                mock(com.courier.modules.support.domain.TicketStatusHistoryRepository.class),
                mock(com.courier.modules.support.domain.CompanyTicketSequenceRepository.class),
                mock(com.courier.modules.company.domain.BranchRepository.class), mock(com.courier.modules.company.domain.CompanyRepository.class),
                mock(com.courier.modules.shipment.application.storage.FileStoragePort.class),
                mock(PublicTrackVerificationLimiter.class),
                Optional.empty());
    }

    private Shipment shipment(ShipmentStatus status, ShipmentStatus... steps) {
        Shipment s = new Shipment();
        s.setId(UUID.randomUUID());
        s.setCompanyId(UUID.randomUUID());
        s.setShipmentNumber("706696");
        s.setTrackingNumber("706696");
        s.setStatus(status);
        s.setBookingDate(LocalDate.of(2026, 12, 1));
        s.setExpectedDeliveryDate(LocalDate.of(2026, 12, 6));
        when(shipments.findAllByTrackingNumberOrShipmentNumberForPublicTracking("706696")).thenReturn(List.of(s));
        List<ShipmentStatusHistory> timeline = new ArrayList<>();
        Instant at = Instant.parse("2026-12-01T06:00:00Z");
        for (ShipmentStatus step : steps) {
            timeline.add(ShipmentStatusHistory.builder().shipmentId(s.getId()).status(step).changedAt(at).build());
            at = at.plusSeconds(86_400);
        }
        when(history.findAllByShipmentIdOrderByChangedAtAsc(s.getId())).thenReturn(timeline);
        return s;
    }

    @Test
    @DisplayName("before outscan the website gets no expected delivery date")
    void hiddenBeforeOutscan() {
        shipment(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED);
        assertThat(service().track("706696").expectedDeliveryDate()).isNull();
    }

    @Test
    @DisplayName("once outscanned the website gets the saved expected delivery date (outscan date + delivery time)")
    void shownAfterOutscan() {
        shipment(ShipmentStatus.IN_SCAN, ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED,
                ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN);
        assertThat(service().track("706696").expectedDeliveryDate()).isEqualTo(LocalDate.of(2026, 12, 6));
    }
}
