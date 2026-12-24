package com.courier.modules.shipment.application;

import com.courier.modules.shipment.api.dto.PublicTrackEventResponse;
import com.courier.modules.shipment.api.dto.PublicTrackResponse;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.PartnerTracking;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Out for delivery with a co-loader or vendor shows as "In transit" (DISPATCHED) on the website (owner, 2026-12-19). */
class PublicTrackingPartnerInTransitTest {

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final ShipmentStatusHistoryRepository history = mock(ShipmentStatusHistoryRepository.class);
    private final DeliveryAssignmentRepository assignments = mock(DeliveryAssignmentRepository.class);

    private PublicTrackingServiceImpl service() {
        PublicTrackingServiceImpl service = new PublicTrackingServiceImpl(shipments, history,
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
        service.setDeliveryAssignments(assignments);
        return service;
    }

    private Shipment outForDelivery(UUID deliveryUser, UUID coLoader, UUID vendor) {
        Shipment s = new Shipment();
        s.setId(UUID.randomUUID());
        s.setCompanyId(UUID.randomUUID());
        s.setShipmentNumber("706696");
        s.setTrackingNumber("706696");
        s.setStatus(ShipmentStatus.OUT_FOR_DELIVERY);
        s.setBookingDate(LocalDate.of(2026, 12, 1));
        when(shipments.findAllByTrackingNumberOrShipmentNumberForPublicTracking("706696")).thenReturn(List.of(s));
        when(history.findAllByShipmentIdOrderByChangedAtAsc(s.getId())).thenReturn(List.of(
                step(s, ShipmentStatus.BOOKED, "2026-12-01T06:00:00Z"),
                step(s, ShipmentStatus.DISPATCHED, "2026-12-01T12:00:00Z"),
                step(s, ShipmentStatus.IN_SCAN, "2026-12-02T06:00:00Z"),
                step(s, ShipmentStatus.OUT_FOR_DELIVERY, "2026-12-02T09:00:00Z")));
        DeliveryAssignment run = new DeliveryAssignment();
        run.reassign(deliveryUser, coLoader, vendor, UUID.randomUUID());
        when(assignments.findByShipmentIdWithinCompany(s.getId(), s.getCompanyId())).thenReturn(Optional.of(run));
        return s;
    }

    private static ShipmentStatusHistory step(Shipment s, ShipmentStatus status, String at) {
        return ShipmentStatusHistory.builder().shipmentId(s.getId()).status(status).changedAt(Instant.parse(at)).build();
    }

    @Test
    @DisplayName("handed to a co-loader: status and the out-for-delivery entry show as in transit")
    void coLoaderShowsInTransit() {
        outForDelivery(null, UUID.randomUUID(), null);
        PublicTrackResponse r = service().track("706696");
        assertThat(r.status()).isEqualTo(ShipmentStatus.DISPATCHED);
        assertThat(r.timeline()).extracting(PublicTrackEventResponse::status).containsExactly(
                ShipmentStatus.BOOKED, ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN, ShipmentStatus.DISPATCHED);
    }

    @Test
    @DisplayName("handed to a vendor: in transit too")
    void vendorShowsInTransit() {
        outForDelivery(null, null, UUID.randomUUID());
        assertThat(service().track("706696").status()).isEqualTo(ShipmentStatus.DISPATCHED);
    }

    @Test
    @DisplayName("a vendor DRS that also names our delivery boy: in transit")
    void vendorWithDeliveryBoyShowsInTransit() {
        outForDelivery(UUID.randomUUID(), null, UUID.randomUUID());
        assertThat(service().track("706696").status()).isEqualTo(ShipmentStatus.DISPATCHED);
    }

    @Test
    @DisplayName("only our own delivery boy: out for delivery as before")
    void ownDeliveryBoyStaysOutForDelivery() {
        outForDelivery(UUID.randomUUID(), null, null);
        PublicTrackResponse r = service().track("706696");
        assertThat(r.status()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(r.timeline()).extracting(PublicTrackEventResponse::status).contains(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    private static PartnerTracking journey(String location, boolean withCourier) {
        return new PartnerTracking("Trackon", "500", "In Transit", "2026-12-03T06:00:00Z", location, null, null, withCourier,
                List.of(new PartnerTracking.Scan("2026-12-03T06:00:00Z", location, "Arrived")));
    }

    private PublicTrackResponse trackWith(Shipment s, PartnerTracking journey) {
        PublicTrackingServiceImpl service = service();
        service.setPartnerTracking((company, shipment, status) ->
                company.equals(s.getCompanyId()) && shipment.equals(s.getId()) ? Optional.ofNullable(journey) : Optional.empty());
        return service.track("706696");
    }

    @Test
    @DisplayName("a delivery user standing for a courier: in transit, at the place the courier last scanned it")
    void courierJourneyGivesTheCurrentLocation() {
        PublicTrackResponse r = trackWith(outForDelivery(UUID.randomUUID(), null, null), journey("NASHIK HUB", true));
        assertThat(r.status()).isEqualTo(ShipmentStatus.DISPATCHED);
        assertThat(r.currentLocation()).isEqualTo("NASHIK HUB");
        assertThat(r.partner().scans()).hasSize(1);
        assertThat(r.carrier()).as("the page still loads sender, receiver and photos").isNull();
    }

    @Test
    @DisplayName("the courier no longer has it: its scans show, its place is not the current location")
    void finishedJourneyIsNotTheCurrentLocation() {
        PublicTrackResponse r = trackWith(outForDelivery(UUID.randomUUID(), null, null), journey("NASHIK HUB", false));
        assertThat(r.status()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(r.currentLocation()).isNull();
        assertThat(r.partner()).isNotNull();
    }
}
