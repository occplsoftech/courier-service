package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PublicTrackingForwarderNumberTest {

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);

    private PublicTrackingServiceImpl service() {
        return new PublicTrackingServiceImpl(shipments,
                mock(com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository.class),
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

    private static Shipment shipment(String shipmentNumber, String forwarderNumber) {
        Shipment s = new Shipment();
        s.setId(UUID.randomUUID());
        s.setCompanyId(UUID.randomUUID());
        s.setShipmentNumber(shipmentNumber);
        s.setTrackingNumber(shipmentNumber);
        s.setForwarderNumber(forwarderNumber);
        s.setStatus(ShipmentStatus.OUT_FOR_DELIVERY);
        s.setBookingDate(LocalDate.of(2026, 12, 1));
        return s;
    }

    @Test
    @DisplayName("a co-loader's forwarder number finds our shipment when no AWB or shipment number matches")
    void tracksByForwarderNumber() {
        when(shipments.findAllByTrackingNumberOrShipmentNumberForPublicTracking("1737738525")).thenReturn(List.of());
        when(shipments.findAllByForwarderNumberForPublicTracking("1737738525"))
                .thenReturn(List.of(shipment("706696", "1737738525")));

        assertThat(service().track(" 1737738525 ").trackingNumber()).isEqualTo("706696");
    }

    @Test
    @DisplayName("our own AWB or shipment number wins over another shipment's forwarder number")
    void ownNumberWins() {
        when(shipments.findAllByTrackingNumberOrShipmentNumberForPublicTracking("706696"))
                .thenReturn(List.of(shipment("706696", null)));

        assertThat(service().track("706696").trackingNumber()).isEqualTo("706696");
        verify(shipments, never()).findAllByForwarderNumberForPublicTracking("706696");
    }

    @Test
    @DisplayName("a forwarder number on two shipments is refused like any ambiguous number")
    void sharedForwarderNumberIsNotFound() {
        when(shipments.findAllByTrackingNumberOrShipmentNumberForPublicTracking("F1")).thenReturn(List.of());
        when(shipments.findAllByForwarderNumberForPublicTracking("F1"))
                .thenReturn(List.of(shipment("1", "F1"), shipment("2", "F1")));

        assertThatThrownBy(() -> service().track("F1")).isInstanceOf(ResourceNotFoundException.class);
    }
}
