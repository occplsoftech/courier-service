package com.courier.modules.shipment.application;

import com.courier.modules.pod.domain.PodVerification;
import com.courier.modules.pod.domain.PodVerificationRepository;
import com.courier.modules.pod.domain.PodVerificationStatus;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.PodOverrideReason;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MyDeliveriesServiceTest {

    private static final UUID ME = UUID.randomUUID();
    private static final UUID COMPANY = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

    private final DeliveryAssignmentRepository assignments = mock(DeliveryAssignmentRepository.class);
    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final PodVerificationRepository pods = mock(PodVerificationRepository.class);
    private final List<Shipment> stored = new ArrayList<>();
    private final List<PodVerification> podRows = new ArrayList<>();
    private MyDeliveriesService service;

    @BeforeEach
    void setUp() {
        service = new MyDeliveriesService(assignments, shipments, pods, Clock.fixed(NOW, ZoneOffset.UTC));
        AuthenticatedUser p = new AuthenticatedUser(ME, COMPANY, "d@x.test", Set.of(Roles.DELIVERY_PERSON), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
        when(shipments.findAllByCompanyIdAndIdIn(eq(COMPANY), anyCollection())).thenAnswer(i -> stored);
        when(pods.findAllByShipmentIdInWithinCompany(anyCollection(), eq(COMPANY))).thenAnswer(i -> podRows);
        when(assignments.findOpenForUsers(any(), anyCollection())).thenReturn(List.of());
        when(assignments.findDeliveredForUsersBetween(any(), anyCollection(), any(), any())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private Shipment shipment(String awb) {
        Shipment s = Shipment.builder().trackingNumber(awb).shipmentNumber("S-" + awb).receiverName("R " + awb)
                .receiverAddress("Addr " + awb).receiverContact("98" + awb).codAmount(new BigDecimal("450")).build();
        ReflectionTestUtils.setField(s, "id", UUID.randomUUID());
        stored.add(s);
        return s;
    }

    private DeliveryAssignment assignment(Shipment s, Instant assignedAt, Instant deliveredAt) {
        DeliveryAssignment a = DeliveryAssignment.builder().shipmentId(s.getId()).deliveryUserId(ME)
                .drsNumber("DRS-1").assignedAt(assignedAt).deliveredAt(deliveredAt)
                .status(deliveredAt == null ? DeliveryAssignmentStatus.ASSIGNED : DeliveryAssignmentStatus.DELIVERED)
                .build();
        return a;
    }

    private void pod(Shipment s, PodVerificationStatus status, String remark) {
        PodVerification v = PodVerification.builder().shipmentId(s.getId()).verificationStatus(status)
                .remark(remark).build();
        podRows.add(v);
    }

    @Test
    void pendingIsOwnOpenAssignmentsNewestFirst() {
        Shipment a = shipment("A1");
        Shipment b = shipment("B1");
        when(assignments.findOpenForUsers(COMPANY, Set.of(ME))).thenReturn(List.of(
                assignment(a, NOW.minus(Duration.ofHours(5)), null), assignment(b, NOW.minus(Duration.ofHours(1)), null)));

        var out = service.mine();

        assertThat(out.pending()).extracting(MyDeliveriesService.Item::trackingNumber).containsExactly("B1", "A1");
        MyDeliveriesService.Item first = out.pending().get(0);
        assertThat(first.receiverName()).isEqualTo("R B1");
        assertThat(first.receiverAddress()).isEqualTo("Addr B1");
        assertThat(first.receiverContact()).isEqualTo("98B1");
        assertThat(first.codAmount()).isEqualByComparingTo("450");
        assertThat(first.drsNumber()).isEqualTo("DRS-1");
        assertThat(first.shipmentNumber()).isEqualTo("S-B1");
        assertThat(first.podState()).isNull();
    }

    @Test
    void deliveredIsLastSevenDays() {
        service.mine();

        verify(assignments).findDeliveredForUsersBetween(COMPANY, Set.of(ME), NOW.minus(Duration.ofDays(7)), NOW);
    }

    @Test
    void podStatesMapped() {
        Shipment none = shipment("N1");
        Shipment over = shipment("O1");
        Shipment chk = shipment("C1");
        Shipment ok = shipment("P1");
        Shipment bad = shipment("F1");
        DeliveryAssignment overA = assignment(over, NOW.minusSeconds(900), NOW.minusSeconds(500));
        overA.setPodOverrideReason(PodOverrideReason.PHONE_BROKEN);
        when(assignments.findDeliveredForUsersBetween(any(), anyCollection(), any(), any())).thenReturn(List.of(
                assignment(none, NOW.minusSeconds(900), NOW.minusSeconds(100)), overA,
                assignment(chk, NOW.minusSeconds(900), NOW.minusSeconds(300)),
                assignment(ok, NOW.minusSeconds(900), NOW.minusSeconds(400)),
                assignment(bad, NOW.minusSeconds(900), NOW.minusSeconds(200))));
        pod(chk, PodVerificationStatus.PENDING, null);
        pod(ok, PodVerificationStatus.PASS, null);
        pod(bad, PodVerificationStatus.FAIL, "photo not clear");

        var out = service.mine();

        assertThat(out.delivered()).extracting(MyDeliveriesService.Item::trackingNumber, MyDeliveriesService.Item::podState)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("N1", "NONE"),
                        org.assertj.core.groups.Tuple.tuple("F1", "REJECTED"),
                        org.assertj.core.groups.Tuple.tuple("C1", "CHECKING"),
                        org.assertj.core.groups.Tuple.tuple("P1", "APPROVED"),
                        org.assertj.core.groups.Tuple.tuple("O1", "NOT_NEEDED"));
        assertThat(out.delivered().get(1).podReason()).isEqualTo("photo not clear");
    }

    @Test
    void podPendingIsNoneAndRejectedRejectedFirst() {
        Shipment none = shipment("N1");
        Shipment bad = shipment("F1");
        Shipment ok = shipment("P1");
        when(assignments.findDeliveredForUsersBetween(any(), anyCollection(), any(), any())).thenReturn(List.of(
                assignment(none, NOW.minusSeconds(900), NOW.minusSeconds(100)),
                assignment(bad, NOW.minusSeconds(900), NOW.minusSeconds(200)),
                assignment(ok, NOW.minusSeconds(900), NOW.minusSeconds(50))));
        pod(bad, PodVerificationStatus.FAIL, null);
        PodVerification v = podRows.get(0);
        v.setVerificationReasons("No signature");
        pod(ok, PodVerificationStatus.PASS, null);

        var out = service.mine();

        assertThat(out.podPending()).extracting(MyDeliveriesService.Item::trackingNumber).containsExactly("F1", "N1");
        assertThat(out.podPending().get(0).podReason()).isEqualTo("No signature");
    }

    @Test
    void countsMatchLists() {
        Shipment p = shipment("Q1");
        Shipment none = shipment("N1");
        Shipment bad = shipment("F1");
        when(assignments.findOpenForUsers(any(), anyCollection())).thenReturn(List.of(assignment(p, NOW, null)));
        when(assignments.findDeliveredForUsersBetween(any(), anyCollection(), any(), any())).thenReturn(List.of(
                assignment(none, NOW.minusSeconds(900), NOW.minusSeconds(100)),
                assignment(bad, NOW.minusSeconds(900), NOW.minusSeconds(200))));
        pod(bad, PodVerificationStatus.FAIL, "x");

        var c = service.mine().counts();

        assertThat(c.pending()).isEqualTo(1);
        assertThat(c.delivered()).isEqualTo(2);
        assertThat(c.podPending()).isEqualTo(2);
        assertThat(c.podRejected()).isEqualTo(1);
    }

    @Test
    void springBuildsItWithoutAClockBean() throws Exception {
        var c = MyDeliveriesService.class.getConstructor(DeliveryAssignmentRepository.class, ShipmentRepository.class,
                PodVerificationRepository.class);
        assertThat(c.isAnnotationPresent(org.springframework.beans.factory.annotation.Autowired.class)).isTrue();
    }
}
