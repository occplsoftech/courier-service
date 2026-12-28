package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.forwarding.shipway.domain.ShipwayOutcome;
import com.courier.modules.forwarding.shipway.domain.ShipwayTracking;
import com.courier.modules.forwarding.shipway.domain.ShipwayTrackingRepository;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient.Track;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.application.ShipmentService.DeliverCommand;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.DeliveryProof;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShipwayStatusApplierTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID SHIPMENT = UUID.randomUUID();
    private static final UUID CO_LOADER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-14T06:00:00Z");

    @Mock
    private ShipmentService shipmentService;
    @Mock
    private ShipwayTrackingRepository repository;

    private ShipwayStatusApplier applier;
    private ShipwayTracking tracking;
    private Shipment shipment;
    private DeliveryAssignment assignment;

    @BeforeEach
    void setUp() {
        applier = new ShipwayStatusApplier(shipmentService, repository);
        tracking = new ShipwayTracking();
        tracking.setCompanyId(COMPANY);
        tracking.setShipmentId(SHIPMENT);
        tracking.setAwb("BD998877");
        tracking.setCarrierId(3);
        tracking.setOrderId("OC1001");
        tracking.setRegisteredAt(NOW.minus(Duration.ofDays(1)));
        shipment = Shipment.builder().build();
        shipment.setStatus(ShipmentStatus.OUT_FOR_DELIVERY);
        assignment = new DeliveryAssignment();
        assignment.setCoLoaderId(CO_LOADER);
        assignment.setStatus(DeliveryAssignmentStatus.ASSIGNED);
        when(shipmentService.getById(SHIPMENT)).thenReturn(shipment);
        when(shipmentService.getDeliveryAssignment(SHIPMENT)).thenReturn(assignment);
        when(repository.save(any(ShipwayTracking.class))).thenAnswer(i -> i.getArgument(0));
    }

    private void apply(String code, String text, String time) {
        applier.apply(tracking, new Track(code, text, "Bluedart", time, "BD998877"), "Bluedart", CO_LOADER, NOW);
    }

    @Test
    void deliveryUserRunDelivers() {
        UUID user = UUID.randomUUID();
        assignment.setCoLoaderId(null);
        assignment.setDeliveryUserId(user);

        applier.apply(tracking, new Track("DEL", "Delivered", "Bluedart", null, "BD998877"), "Bluedart", null, user, NOW);

        verify(shipmentService).deliver(eq(SHIPMENT), any());
        assertThat(tracking.getOutcome()).isEqualTo(ShipwayOutcome.DELIVERED);
    }

    @Test
    void deliveryUserRunGivenToSomeoneElseIsLeftAlone() {
        assignment.setCoLoaderId(null);
        assignment.setDeliveryUserId(UUID.randomUUID());

        applier.apply(tracking, new Track("DEL", "Delivered", "Bluedart", null, "BD998877"), "Bluedart", null, UUID.randomUUID(), NOW);

        verify(shipmentService, never()).deliver(any(), any());
        assertThat(tracking.getStoppedReason()).isEqualTo("STAFF_UPDATED");
    }

    @Test
    void awbMismatchChangesNothing() {
        applier.apply(tracking, new Track("DEL", "Delivered", "Bluedart", null, "SOMEONE-ELSE-1"), "Bluedart", CO_LOADER, NOW);

        verify(shipmentService, never()).deliver(any(), any());
        assertThat(tracking.getOutcome()).isNotEqualTo(ShipwayOutcome.DELIVERED);
        assertThat(tracking.getStoppedReason()).isNull();
        assertThat(tracking.getPushError()).contains("SOMEONE-ELSE-1").contains("BD998877");
    }

    @Test
    void awbWithSpacesTypedInIsTheSameAwb() {
        tracking.setAwb("MNM        1737738 555");

        applier.apply(tracking, new Track("DEL", "Delivered", "Bluedart", "2026-12-13 15:20:00", "MNM1737738555"),
                "Bluedart", CO_LOADER, NOW);

        verify(shipmentService).deliver(eq(SHIPMENT), any());
        assertThat(tracking.getPushError()).isNull();
    }

    @Test
    void delCallsDeliverWithPartnerDate() {
        apply("DEL", "Delivered", "2026-12-13 15:20:00");

        ArgumentCaptor<DeliverCommand> cmd = ArgumentCaptor.forClass(DeliverCommand.class);
        verify(shipmentService).deliver(eq(SHIPMENT), cmd.capture());
        assertThat(cmd.getValue().receiverName()).isEqualTo("Delivered by Bluedart");
        assertThat(cmd.getValue().remarks()).isEqualTo("Updated from Shipway: Delivered");
        assertThat(cmd.getValue().proof()).isEqualTo(DeliveryProof.DROP);
        assertThat(cmd.getValue().deliveredOn()).isEqualTo(LocalDate.of(2026, 12, 13));
        assertThat(cmd.getValue().overrideReason())
                .isEqualTo(com.courier.modules.shipment.domain.PodOverrideReason.COURIER_PARTNER);
        assertThat(cmd.getValue().overrideNote()).isEqualTo("Delivered by Bluedart per Shipway");
        assertThat(tracking.getOutcome()).isEqualTo(ShipwayOutcome.DELIVERED);
        assertThat(tracking.getStoppedReason()).isEqualTo("DELIVERED");
        assertThat(tracking.getStatusCode()).isEqualTo("DEL");
    }

    private DeliverCommand delivered() {
        ArgumentCaptor<DeliverCommand> cmd = ArgumentCaptor.forClass(DeliverCommand.class);
        verify(shipmentService).deliver(eq(SHIPMENT), cmd.capture());
        return cmd.getValue();
    }

    @Test
    void deliveredBeforeTheDrsWasMadeTakesTheDrsDateAndKeepsTheCouriersInTheRemark() {
        shipment.setBookingDate(LocalDate.of(2026, 12, 2));
        assignment.setAssignedAt(Instant.parse("2026-12-26T09:50:58Z"));

        apply("DEL", "Delivered", "2026-12-05 15:26:00");

        DeliverCommand cmd = delivered();
        assertThat(cmd.deliveredOn()).isEqualTo(LocalDate.of(2026, 12, 26));
        assertThat(cmd.remarks()).isEqualTo("Updated from Shipway: Delivered (delivered on 05-12-2026, before the DRS was made)");
        assertThat(tracking.getOutcome()).isEqualTo(ShipwayOutcome.DELIVERED);
        assertThat(tracking.getPushError()).isNull();
    }

    @Test
    void theDrsDayIsTheIndianDay() {
        assignment.setAssignedAt(Instant.parse("2026-12-12T19:30:00Z")); // 13 Dec, 01:00 in India

        apply("DEL", "Delivered", "2026-12-13 15:20:00");

        DeliverCommand cmd = delivered();
        assertThat(cmd.deliveredOn()).isEqualTo(LocalDate.of(2026, 12, 13));
        assertThat(cmd.remarks()).isEqualTo("Updated from Shipway: Delivered");
    }

    @Test
    void deliveredBeforeTheBookingIsAnotherParcel() {
        shipment.setBookingDate(LocalDate.of(2026, 12, 10));

        apply("DEL", "Delivered", "2026-12-09 15:20:00");

        verify(shipmentService, never()).deliver(any(), any());
        assertThat(tracking.getOutcome()).isEqualTo(ShipwayOutcome.NONE);
        assertThat(tracking.getPushError()).contains("09-12-2026").contains("before this shipment was booked");
    }

    @Test
    void delWithBadTimeDeliversToday() {
        apply("DEL", "Delivered", "yesterday-ish");

        ArgumentCaptor<DeliverCommand> cmd = ArgumentCaptor.forClass(DeliverCommand.class);
        verify(shipmentService).deliver(eq(SHIPMENT), cmd.capture());
        assertThat(cmd.getValue().deliveredOn()).isNull();
    }

    @Test
    void rtoCallsReturnToSenderOnce() {
        apply("RTO", "RTO Initiated", null);

        verify(shipmentService).returnToSender(SHIPMENT, "Returned by Bluedart (Shipway)");
        assertThat(tracking.getOutcome()).isEqualTo(ShipwayOutcome.RTO);
        assertThat(tracking.getStoppedReason()).isEqualTo("RTO");
    }

    @Test
    void rtdAfterRtoStartedByStaffDoesNothing() {
        shipment.setRto(true);

        apply("RTD", "RTO Delivered", null);

        verify(shipmentService, never()).returnToSender(any(), anyString());
        assertThat(tracking.getStoppedReason()).isEqualTo("STAFF_UPDATED");
    }

    @Test
    void canAndLostFlagOnly() {
        apply("LOST", "Shipment Lost", null);

        verify(shipmentService, never()).deliver(any(), any());
        verify(shipmentService, never()).returnToSender(any(), anyString());
        assertThat(tracking.getOutcome()).isEqualTo(ShipwayOutcome.FLAGGED);
        assertThat(tracking.getStoppedReason()).isNull();
        assertThat(tracking.getNextCheckAt()).isEqualTo(NOW.plus(Duration.ofHours(1)));
    }

    @Test
    void intOnlySavesText() {
        apply("INT", "In Transit, Pune hub", "2026-12-14 09:10:00");

        verify(shipmentService, never()).deliver(any(), any());
        assertThat(tracking.getStatusText()).isEqualTo("In Transit, Pune hub");
        assertThat(tracking.getStatusAt()).isEqualTo("2026-12-14 09:10:00");
        assertThat(tracking.getCheckedAt()).isEqualTo(NOW);
        assertThat(tracking.getOutcome()).isEqualTo(ShipwayOutcome.NONE);
        assertThat(tracking.getStoppedReason()).isNull();
    }

    @Test
    void alreadyDeliveredByStaffStopsWithStaffUpdated() {
        shipment.setStatus(ShipmentStatus.DELIVERED);

        apply("DEL", "Delivered", null);

        verify(shipmentService, never()).deliver(any(), any());
        assertThat(tracking.getStoppedReason()).isEqualTo("STAFF_UPDATED");
        assertThat(tracking.getStatusCode()).isEqualTo("DEL");
    }

    @Test
    void reassignedToAnotherCoLoaderStops() {
        assignment.setCoLoaderId(UUID.randomUUID());

        apply("DEL", "Delivered", null);

        verify(shipmentService, never()).deliver(any(), any());
        assertThat(tracking.getStoppedReason()).isEqualTo("STAFF_UPDATED");
    }

    @Test
    void deliverRefusedKeepsTextAndRetries() {
        when(shipmentService.deliver(eq(SHIPMENT), any())).thenThrow(new BusinessRuleException("POD photo needed"));

        apply("DEL", "Delivered", null);

        assertThat(tracking.getOutcome()).isEqualTo(ShipwayOutcome.NONE);
        assertThat(tracking.getStoppedReason()).isNull();
        assertThat(tracking.getPushError()).isEqualTo("POD photo needed");
        assertThat(tracking.getStatusCode()).isEqualTo("DEL");
    }

    private static Track journey(String awb) {
        return new Track("INT", "In Transit", "Bluedart", "2026-12-14 09:00:00", awb, "NASHIK HUB", "2026-12-16", "https://bluedart.com/1",
                java.util.List.of(new com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient.Scan(
                        "2026-12-14 09:00:00", "NASHIK HUB", "Arrived")));
    }

    @Test
    void theJourneyIsSavedAndAnAnswerWithoutScansKeepsIt() {
        applier.apply(tracking, journey("BD998877"), "Bluedart", CO_LOADER, NOW);
        assertThat(tracking.getLocation()).isEqualTo("NASHIK HUB");
        assertThat(tracking.getScans()).contains("Arrived");

        apply("INT", "In Transit", null);
        assertThat(tracking.getScans()).contains("Arrived");
    }

    @Test
    void anotherParcelsJourneyIsNeverSaved() {
        applier.apply(tracking, journey("SOMEONE-ELSE"), "Bluedart", CO_LOADER, NOW);
        assertThat(tracking.getLocation()).isNull();
        assertThat(tracking.getScans()).isNull();
        assertThat(ShipwayStatusApplier.otherParcel(tracking)).isTrue();
    }
}
