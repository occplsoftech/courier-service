package com.courier.modules.shipment.application;

import com.courier.modules.shipment.api.dto.PublicTrackEventResponse;
import com.courier.modules.shipment.api.dto.PublicTrackResponse;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryJourney.Kind;
import com.courier.modules.shipment.domain.UndeliveredReason;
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

/** Failed attempts, new tries and the return to the sender on the public tracking page (owner, 2026-12-28). */
class PublicTrackingJourneyTest {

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

    private final Shipment s = new Shipment();
    private final List<ShipmentStatusHistory> rows = new java.util.ArrayList<>();
    private Instant at = Instant.parse("2026-12-20T06:00:00Z");

    private void add(ShipmentStatus status, String remarks) {
        at = at.plusSeconds(3600);
        rows.add(ShipmentStatusHistory.builder().status(status).remarks(remarks).changedAt(at).build());
    }

    private PublicTrackResponse track(ShipmentStatus now) {
        s.setId(UUID.randomUUID());
        s.setCompanyId(UUID.randomUUID());
        s.setShipmentNumber("759493");
        s.setTrackingNumber("759493");
        s.setStatus(now);
        s.setBookingDate(LocalDate.of(2026, 12, 20));
        when(shipments.findAllByTrackingNumberOrShipmentNumberForPublicTracking("759493")).thenReturn(List.of(s));
        when(history.findAllByShipmentIdOrderByChangedAtAsc(s.getId())).thenReturn(rows);
        return service().track("759493");
    }

    private void twoFailedAttempts() {
        add(ShipmentStatus.BOOKED, null);
        add(ShipmentStatus.IN_SCAN, "In scan");
        add(ShipmentStatus.OUT_FOR_DELIVERY, "DRS DRS000100");
        add(ShipmentStatus.IN_SCAN, "Delivery attempt 1 failed: Receiver not available (call Ramesh 9800000000)");
        add(ShipmentStatus.OUT_FOR_DELIVERY, "DRS DRS000101");
        add(ShipmentStatus.IN_SCAN, "Delivery attempt 2 failed: Other (dog at the gate)");
    }

    @Test
    @DisplayName("every failed attempt and new try is its own step, and the status reads Undelivered")
    void failedAttempts() {
        twoFailedAttempts();
        s.setUndeliveredOpen(true);
        s.setFailedAttempts(2);
        s.setUndeliveredReason(UndeliveredReason.REFUSED);
        PublicTrackResponse r = track(ShipmentStatus.IN_SCAN);
        assertThat(r.timeline()).extracting(PublicTrackEventResponse::title).containsExactly(null, null, null,
                "Undelivered (attempt 1)", "Out for delivery again (attempt 2)", "Undelivered (attempt 2)");
        assertThat(r.currentStep()).isEqualTo(Kind.UNDELIVERED);
        assertThat(r.currentTitle()).isEqualTo("Undelivered (attempt 2)");
        assertThat(r.currentReason()).isEqualTo("Receiver refused");
    }

    @Test
    @DisplayName("the public answer carries the fixed reason only, never a staff note or who returned it")
    void noFreeText() {
        twoFailedAttempts();
        add(ShipmentStatus.READY_FOR_MANIFEST, "Return to sender started: Returned by Shree Anjani Courier (Shipway)");
        PublicTrackResponse r = track(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(r.timeline()).extracting(PublicTrackEventResponse::reason)
                .containsExactly(null, null, null, "Receiver not available", null, null, null);
        assertThat(r.toString()).doesNotContain("Ramesh", "9800000000", "dog", "Anjani", "Shipway", "DRS0001");
    }

    @Test
    @DisplayName("the whole return is shown: started, on the way, back at the booking branch, returned")
    void returnJourney() {
        twoFailedAttempts();
        add(ShipmentStatus.READY_FOR_MANIFEST, "Return to sender started: refused");
        add(ShipmentStatus.MANIFEST_CREATED, null);
        add(ShipmentStatus.DISPATCHED, null);
        add(ShipmentStatus.IN_SCAN, "Back at the booking branch, to be handed to the sender");
        s.setRto(true);
        assertThat(track(ShipmentStatus.IN_SCAN).currentTitle()).isEqualTo("Returning to sender (RTO)");
        add(ShipmentStatus.RETURNED, "Returned to sender, received by Suresh");
        PublicTrackResponse r = track(ShipmentStatus.RETURNED);
        assertThat(r.timeline().subList(6, 11)).extracting(PublicTrackEventResponse::title).containsExactly(
                "Return to sender started (RTO)", "Return: ready to leave", "Return: on the way back",
                "Return: back at the booking branch", "Returned to sender");
        assertThat(r.currentStep()).isNull();
        assertThat(r.toString()).doesNotContain("Suresh");
    }

    @Test
    @DisplayName("delivered at the second try: the failed one stays in the history, the status is Delivered")
    void deliveredAfterFailure() {
        add(ShipmentStatus.OUT_FOR_DELIVERY, "DRS");
        add(ShipmentStatus.IN_SCAN, "Delivery attempt 1 failed: Premises closed");
        add(ShipmentStatus.OUT_FOR_DELIVERY, "DRS");
        add(ShipmentStatus.DELIVERED, "Delivered");
        PublicTrackResponse r = track(ShipmentStatus.DELIVERED);
        assertThat(r.timeline()).extracting(PublicTrackEventResponse::step)
                .containsExactly(null, Kind.UNDELIVERED, Kind.REATTEMPT, null);
        assertThat(r.currentStep()).isNull();
    }

    @Test
    @DisplayName("out again with a co-loader reads In transit again, as the website never says Out for delivery for one")
    void reattemptWithCoLoader() {
        add(ShipmentStatus.OUT_FOR_DELIVERY, "DRS");
        add(ShipmentStatus.IN_SCAN, "Delivery attempt 1 failed: Premises closed");
        add(ShipmentStatus.OUT_FOR_DELIVERY, "DRS");
        DeliveryAssignment run = new DeliveryAssignment();
        run.reassign(null, UUID.randomUUID(), null, UUID.randomUUID());
        when(assignments.findByShipmentIdWithinCompany(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(Optional.of(run));
        PublicTrackResponse r = track(ShipmentStatus.OUT_FOR_DELIVERY);
        assertThat(r.timeline().get(2).title()).isEqualTo("In transit again (attempt 2)");
        assertThat(r.timeline().get(2).status()).isEqualTo(ShipmentStatus.DISPATCHED);
    }

    private void move(ShipmentStatus previous, ShipmentStatus status, String remarks) {
        add(status, null);
        rows.set(rows.size() - 1, ShipmentStatusHistory.builder().previousStatus(previous).status(status).remarks(remarks)
                .changedAt(at).build());
    }

    @Test
    @DisplayName("taken off a loading sheet: neither that sheet nor a second in-scan is shown")
    void removedFromLoadingSheet() {
        move(null, ShipmentStatus.IN_SCAN, "Imported from the old software");
        Instant imported = at;
        move(ShipmentStatus.IN_SCAN, ShipmentStatus.MANIFEST_CREATED, "Sent on from this branch: added to manifest");
        move(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.IN_SCAN, "Removed from manifest, back at this branch for delivery");
        assertThat(track(ShipmentStatus.IN_SCAN).timeline()).extracting(PublicTrackEventResponse::status, PublicTrackEventResponse::changedAt)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(ShipmentStatus.IN_SCAN, imported));

        move(ShipmentStatus.IN_SCAN, ShipmentStatus.MANIFEST_CREATED, "Sent on from this branch: added to manifest");
        assertThat(track(ShipmentStatus.MANIFEST_CREATED).timeline()).extracting(PublicTrackEventResponse::status, PublicTrackEventResponse::changedAt)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(ShipmentStatus.IN_SCAN, imported),
                        org.assertj.core.groups.Tuple.tuple(ShipmentStatus.MANIFEST_CREATED, at));
    }

    @Test
    @DisplayName("taken off its first loading sheet: booked once, not twice")
    void removedBeforeLeaving() {
        move(null, ShipmentStatus.BOOKED, null);
        move(ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED, null);
        move(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.BOOKED, "Removed from manifest");
        assertThat(track(ShipmentStatus.BOOKED).timeline()).extracting(PublicTrackEventResponse::status)
                .containsExactly(ShipmentStatus.BOOKED);
    }

    @Test
    @DisplayName("a parcel taken straight off a loading sheet for delivery did arrive: that in-scan stays")
    void takenForDirectDelivery() {
        move(null, ShipmentStatus.BOOKED, null);
        move(ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED, null);
        move(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.IN_SCAN, "Taken for direct delivery at this branch (was MANIFEST_CREATED)");
        assertThat(track(ShipmentStatus.IN_SCAN).timeline()).extracting(PublicTrackEventResponse::status)
                .containsExactly(ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.IN_SCAN);
    }
}
