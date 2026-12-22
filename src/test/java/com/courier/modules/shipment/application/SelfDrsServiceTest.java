package com.courier.modules.shipment.application;

import com.courier.modules.shipment.application.ShipmentService.BulkMovementResult;
import com.courier.modules.shipment.application.ShipmentService.MovementOutcome;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.RiderDutyPort;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.UserLookupPort;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SelfDrsServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID OTHER_BRANCH = UUID.randomUUID();
    private static final UUID VEHICLE = UUID.randomUUID();

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final DeliveryAssignmentRepository assignments = mock(DeliveryAssignmentRepository.class);
    private final UserLookupPort users = mock(UserLookupPort.class);
    private final RiderDutyPort duty = mock(RiderDutyPort.class);
    private final ShipmentService shipmentService = mock(ShipmentService.class);
    private final com.courier.modules.shipment.domain.PortalPickupPort portal =
            mock(com.courier.modules.shipment.domain.PortalPickupPort.class);
    private final SelfDrsService service = new SelfDrsService(shipments, assignments, users, duty, shipmentService, portal);

    @BeforeEach
    void signIn() {
        signInAs("DELIVERY_OPERATOR");
        when(users.placeOf(CALLER, COMPANY)).thenReturn(Optional.of(BRANCH));
        when(duty.onDuty(COMPANY, CALLER)).thenReturn(true);
        when(assignments.findByShipmentIdWithinCompany(any(), eq(COMPANY))).thenReturn(Optional.empty());
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void signInAs(String role) {
        AuthenticatedUser u = new AuthenticatedUser(CALLER, COMPANY, "r@x.test", Set.of(role), "t");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u, null, u.authorities()));
    }

    private Shipment stored(String number, ShipmentStatus status, UUID booking, UUID delivery) {
        Shipment s = Shipment.builder().trackingNumber(number).shipmentNumber("S-" + number)
                .bookingBranchId(booking).deliveryBranchId(delivery).receiverName("Asha").deliveryPincode("411038")
                .codAmount(new BigDecimal("250")).build();
        org.springframework.test.util.ReflectionTestUtils.setField(s, "id", UUID.randomUUID());
        s.setCompanyId(COMPANY);
        s.forceStatus(status);
        when(shipments.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(eq(COMPANY), eq(List.of(number))))
                .thenReturn(List.of(s));
        when(shipments.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        return s;
    }

    @Test
    void checkOkForLocalBooking() {
        Shipment s = stored("AWB1", ShipmentStatus.BOOKED, BRANCH, null);

        SelfDrsService.SelfDrsCheck c = service.check("AWB1");

        assertThat(c.ok()).isTrue();
        assertThat(c.shipmentId()).isEqualTo(s.getId());
        assertThat(c.kind()).isEqualTo(SelfDrsRules.Kind.LOCAL_BOOKING);
        assertThat(c.receiverName()).isEqualTo("Asha");
        assertThat(c.area()).isEqualTo("411038");
        assertThat(c.codAmount()).isEqualByComparingTo("250");
        assertThat(c.shipmentNumber()).isEqualTo("S-AWB1");
    }

    @Test
    void checkIssuesACustomerBookingStillWaitingAsAPickup() {
        Shipment s = stored("OCC100", ShipmentStatus.BOOKED, BRANCH, null);
        when(shipments.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(eq(COMPANY), anyCollection())).thenReturn(List.of());
        when(portal.issueAt(COMPANY, "OCC100", BRANCH)).thenReturn(Optional.of(
                new com.courier.modules.shipment.domain.PortalPickupPort.Issued("S-OCC100", null)));
        when(shipments.findByCompanyIdAndShipmentNumber(COMPANY, "S-OCC100")).thenReturn(Optional.of(s));

        SelfDrsService.SelfDrsCheck c = service.check("occ100");

        assertThat(c.ok()).isTrue();
        assertThat(c.shipmentId()).isEqualTo(s.getId());
    }

    @Test
    void checkSaysWhyACustomerPickupCannotBeTaken() {
        when(shipments.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(eq(COMPANY), anyCollection())).thenReturn(List.of());
        when(portal.issueAt(COMPANY, "OCC100", BRANCH)).thenReturn(Optional.of(
                new com.courier.modules.shipment.domain.PortalPickupPort.Issued(null, "Not at your branch.")));

        SelfDrsService.SelfDrsCheck c = service.check("OCC100");

        assertThat(c.ok()).isFalse();
        assertThat(c.shipmentId()).isNull();
        assertThat(c.reason()).isEqualTo("Not at your branch.");
    }

    @Test
    void checkOfAnExistingShipmentIssuesNothing() {
        stored("AWB1", ShipmentStatus.BOOKED, BRANCH, null);
        service.check("AWB1");
        verify(portal, never()).issueAt(any(), any(), any());
    }

    @Test
    void checkTrimsAndUppercases() {
        stored("AWB1", ShipmentStatus.IN_SCAN, OTHER_BRANCH, BRANCH);

        assertThat(service.check("  awb1 ").ok()).isTrue();
    }

    @Test
    void checkNotFound() {
        when(shipments.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(eq(COMPANY), anyCollection())).thenReturn(List.of());

        SelfDrsService.SelfDrsCheck c = service.check("NOPE");

        assertThat(c.ok()).isFalse();
        assertThat(c.reason()).isEqualTo("No shipment with this number.");
        assertThat(c.trackingNumber()).isEqualTo("NOPE");
    }

    @Test
    void checkMineFlag() {
        Shipment s = stored("AWB1", ShipmentStatus.OUT_FOR_DELIVERY, OTHER_BRANCH, BRANCH);
        DeliveryAssignment a = DeliveryAssignment.builder().build();
        a.setDeliveryUserId(CALLER);
        when(assignments.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(a));

        SelfDrsService.SelfDrsCheck c = service.check("AWB1");

        assertThat(c.ok()).isFalse();
        assertThat(c.mine()).isTrue();
    }

    @Test
    void offDutyRejected() {
        when(duty.onDuty(COMPANY, CALLER)).thenReturn(false);

        assertThatThrownBy(() -> service.check("AWB1")).isInstanceOf(BusinessRuleException.class).hasMessage("Go on duty first.");
    }

    @Test
    void noBranchRejected() {
        when(users.placeOf(CALLER, COMPANY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.check("AWB1")).isInstanceOf(BusinessRuleException.class)
                .hasMessage("You are not assigned to a branch.");
    }

    @Test
    void notRiderForbidden() {
        signInAs("BOOKING_OPERATOR");

        assertThatThrownBy(() -> service.check("AWB1")).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void startAssignsOnlyOkToCaller() {
        Shipment good = stored("AWB1", ShipmentStatus.IN_SCAN, OTHER_BRANCH, BRANCH);
        Shipment away = stored("AWB2", ShipmentStatus.IN_SCAN, BRANCH, OTHER_BRANCH);
        when(shipmentService.startOwnDrs(List.of(good.getId()), CALLER, VEHICLE)).thenReturn(
                new BulkMovementResult(List.of(new MovementOutcome("S-AWB1", true, null)), "DRS-9"));

        SelfDrsService.SelfDrsResult r = service.start(List.of(good.getId(), away.getId()), VEHICLE);

        verify(shipmentService).startOwnDrs(List.of(good.getId()), CALLER, VEHICLE);
        assertThat(r.drsNumber()).isEqualTo("DRS-9");
        assertThat(r.rows()).extracting(SelfDrsService.SelfDrsResult.Row::ok).containsExactly(true, false);
        assertThat(r.rows().get(1).reason()).isEqualTo("Not at your branch.");
        assertThat(r.rows().get(0).trackingNumber()).isEqualTo("AWB1");
        assertThat(r.rows()).extracting(SelfDrsService.SelfDrsResult.Row::shipmentNumber)
                .containsExactly("S-AWB1", "S-AWB2");
    }

    @Test
    void startReportsRaceAsFailedRow() {
        Shipment good = stored("AWB1", ShipmentStatus.IN_SCAN, OTHER_BRANCH, BRANCH);
        when(shipmentService.startOwnDrs(List.of(good.getId()), CALLER, null)).thenReturn(new BulkMovementResult(
                List.of(new MovementOutcome("S-AWB1", false, "Cannot be assigned — currently OUT_FOR_DELIVERY.")), "DRS-9"));

        SelfDrsService.SelfDrsResult r = service.start(List.of(good.getId()), null);

        assertThat(r.rows().get(0).ok()).isFalse();
        assertThat(r.rows().get(0).reason()).isEqualTo("Cannot be assigned — currently OUT_FOR_DELIVERY.");
    }

    @Test
    void startAllRejectedMakesNoDrs() {
        Shipment away = stored("AWB2", ShipmentStatus.IN_SCAN, BRANCH, OTHER_BRANCH);

        SelfDrsService.SelfDrsResult r = service.start(List.of(away.getId()), null);

        verify(shipmentService, never()).startOwnDrs(anyCollection(), any(), any());
        assertThat(r.drsNumber()).isNull();
        assertThat(r.rows()).hasSize(1);
    }

    @Test
    void startDedupes() {
        Shipment good = stored("AWB1", ShipmentStatus.IN_SCAN, OTHER_BRANCH, BRANCH);
        when(shipmentService.startOwnDrs(List.of(good.getId()), CALLER, null)).thenReturn(
                new BulkMovementResult(List.of(new MovementOutcome("S-AWB1", true, null)), "DRS-9"));

        SelfDrsService.SelfDrsResult r = service.start(List.of(good.getId(), good.getId()), null);

        assertThat(r.rows()).hasSize(1);
    }

    @Test
    void startRejectsEmptyAndOverHundred() {
        assertThatThrownBy(() -> service.start(List.of(), null)).hasMessage("Send 1 to 100 shipments.");
        List<UUID> many = java.util.stream.Stream.generate(UUID::randomUUID).limit(101).toList();
        assertThatThrownBy(() -> service.start(many, null)).hasMessage("Send 1 to 100 shipments.");
    }

    @Test
    void startUnknownIdIsFailedRow() {
        UUID ghost = UUID.randomUUID();
        when(shipments.findByIdWithinCompany(ghost, COMPANY)).thenReturn(Optional.empty());

        SelfDrsService.SelfDrsResult r = service.start(List.of(ghost), null);

        assertThat(r.rows().get(0).ok()).isFalse();
        assertThat(r.rows().get(0).reason()).isEqualTo("No shipment with this number.");
    }

    @Test
    void checkHidesDetailsWhenNotTakeable() {
        stored("AWB2", ShipmentStatus.IN_SCAN, BRANCH, OTHER_BRANCH);

        SelfDrsService.SelfDrsCheck c = service.check("AWB2");

        assertThat(c.ok()).isFalse();
        assertThat(c.receiverName()).isNull();
        assertThat(c.area()).isNull();
        assertThat(c.codAmount()).isNull();
        assertThat(c.shipmentId()).isNull();
        assertThat(c.shipmentNumber()).as("his own scan: the number is no customer detail").isEqualTo("S-AWB2");
    }

    @Test
    void startCountsMineAsDone() {
        Shipment s = stored("AWB1", ShipmentStatus.OUT_FOR_DELIVERY, OTHER_BRANCH, BRANCH);
        DeliveryAssignment a = DeliveryAssignment.builder().build();
        a.setDeliveryUserId(CALLER);
        a.setDrsNumber("DRS-7");
        when(assignments.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(a));

        SelfDrsService.SelfDrsResult r = service.start(List.of(s.getId()), null);

        verify(shipmentService, never()).startOwnDrs(anyCollection(), any(), any());
        assertThat(r.rows().get(0).ok()).isTrue();
        assertThat(r.drsNumber()).isEqualTo("DRS-7");
    }
}
