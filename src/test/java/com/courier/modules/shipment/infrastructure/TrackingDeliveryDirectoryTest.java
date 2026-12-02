package com.courier.modules.shipment.infrastructure;

import com.courier.modules.pod.domain.PodVerificationRepository;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.tracking.domain.DeliveryActivityPort.DayCounts;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TrackingDeliveryDirectoryTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final LocalDate DAY = LocalDate.of(2026, 12, 2);

    private final DeliveryAssignmentRepository repo = mock(DeliveryAssignmentRepository.class);
    private final TrackingDeliveryDirectory directory =
            new TrackingDeliveryDirectory(repo, mock(PodVerificationRepository.class), mock(ShipmentRepository.class));

    private static DeliveryAssignment row(String drs, Instant assignedAt, DeliveryAssignmentStatus status, Instant deliveredAt) {
        return DeliveryAssignment.builder().deliveryUserId(USER).drsNumber(drs).assignedAt(assignedAt)
                .status(status).deliveredAt(deliveredAt).build();
    }

    private void stub(List<DeliveryAssignment> open, List<DeliveryAssignment> delivered, List<DeliveryAssignment> today) {
        when(repo.findOpenForUsers(any(), any())).thenReturn(open);
        when(repo.findDeliveredForUsersBetween(any(), any(), any(), any())).thenReturn(delivered);
        when(repo.findForUsersAssignedBetween(any(), any(), any(), any())).thenReturn(today);
    }

    @Test
    void pendingIncludesYesterdaysOpenAssignment() {
        Instant yesterday = Instant.parse("2026-12-01T05:00:00Z");
        stub(List.of(row("DRS1", yesterday, DeliveryAssignmentStatus.ASSIGNED, null)), List.of(), List.of());

        DayCounts c = directory.countsOn(COMPANY, List.of(USER), DAY).get(USER);

        assertThat(c.pending()).isEqualTo(1);
        assertThat(c.delivered()).isZero();
    }

    @Test
    void deliveredTodayByDeliveredAt() {
        // Assigned yesterday, delivered today: counts as delivered today.
        Instant yesterday = Instant.parse("2026-12-01T05:00:00Z");
        Instant today = Instant.parse("2026-12-02T05:00:00Z");
        stub(List.of(), List.of(row("DRS1", yesterday, DeliveryAssignmentStatus.DELIVERED, today)), List.of());

        Map<UUID, DayCounts> counts = directory.countsOn(COMPANY, List.of(USER), DAY);

        assertThat(counts.get(USER).delivered()).isEqualTo(1);
        assertThat(counts.get(USER).pending()).isZero();
    }

    @Test
    void currentDrsIsNewestOpenRun() {
        Instant d1 = Instant.parse("2026-11-30T05:00:00Z");
        Instant d2 = Instant.parse("2026-12-01T05:00:00Z");
        Instant d3 = Instant.parse("2026-12-02T05:00:00Z");
        // DRS3 is the newest run today but fully delivered; DRS2 is the newest with an open parcel.
        stub(List.of(row("DRS1", d1, DeliveryAssignmentStatus.ASSIGNED, null), row("DRS2", d2, DeliveryAssignmentStatus.ASSIGNED, null)),
                List.of(row("DRS3", d3, DeliveryAssignmentStatus.DELIVERED, d3)),
                List.of(row("DRS3", d3, DeliveryAssignmentStatus.DELIVERED, d3)));
        assertThat(directory.countsOn(COMPANY, List.of(USER), DAY).get(USER).currentDrsNumber()).isEqualTo("DRS2");

        // Nothing open: fall back to the newest run assigned today.
        stub(List.of(), List.of(row("DRS3", d3, DeliveryAssignmentStatus.DELIVERED, d3)),
                List.of(row("DRS3", d3, DeliveryAssignmentStatus.DELIVERED, d3)));
        assertThat(directory.countsOn(COMPANY, List.of(USER), DAY).get(USER).currentDrsNumber()).isEqualTo("DRS3");
    }

    @Test
    void openQueryCountsOnlyOutForDeliveryShipments() throws Exception {
        // An ASSIGNED row whose shipment went back to IN_SCAN after a failed attempt must not count as pending.
        // Without Docker the JPQL cannot run, so assert the query text carries the shipment join and both company scopes.
        String q = DeliveryAssignmentRepository.class
                .getMethod("findOpenForUsers", UUID.class, java.util.Collection.class)
                .getAnnotation(org.springframework.data.jpa.repository.Query.class).value();
        assertThat(q).contains("s.id = d.shipmentId")
                .contains("s.status = com.courier.modules.shipment.domain.ShipmentStatus.OUT_FOR_DELIVERY")
                .contains("d.companyId = :companyId").contains("s.companyId = :companyId")
                .contains("DeliveryAssignmentStatus.ASSIGNED");
    }
}
