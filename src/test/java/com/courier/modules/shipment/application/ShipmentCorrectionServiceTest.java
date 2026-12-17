package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ShipmentCorrectionServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final ShipmentStatusHistoryRepository history = mock(ShipmentStatusHistoryRepository.class);
    private final DeliveryAssignmentRepository assignments = mock(DeliveryAssignmentRepository.class);
    private final ShipmentService shipmentService = mock(ShipmentService.class);
    private final ShipmentCorrectionService service = new ShipmentCorrectionService(shipments, history, assignments,
            shipmentService, mock(AuditService.class), mock(PlatformTransactionManager.class), Clock.fixed(NOW, ZoneOffset.UTC));

    private Shipment shipment;
    private final List<ShipmentStatusHistory> timeline = new ArrayList<>();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        shipment = new Shipment();
        shipment.setCompanyId(COMPANY);
        shipment.setShipmentNumber("748727");
        shipment.setStatus(ShipmentStatus.IN_SCAN);
        shipment.setBookingDate(LocalDate.parse("2026-12-15"));
        when(shipments.findById(shipment.getId())).thenReturn(Optional.of(shipment));
        when(shipments.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(eq(COMPANY), any())).thenReturn(List.of(shipment));
        when(history.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(timeline);
        when(assignments.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.empty());
        timeline.add(step(ShipmentStatus.DISPATCHED, "2026-12-15T12:00:00Z"));
        timeline.add(step(ShipmentStatus.IN_SCAN, "2026-12-16T06:00:00Z"));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private ShipmentStatusHistory step(ShipmentStatus status, String at) {
        ShipmentStatusHistory h = ShipmentStatusHistory.builder().shipmentId(shipment.getId()).status(status)
                .changedAt(Instant.parse(at)).build();
        h.setCompanyId(COMPANY);
        return h;
    }

    @Test
    @DisplayName("lookup lists each found shipment with its step dates, and the numbers that match nothing")
    void lookup() {
        var r = service.lookup(List.of(" 748727 ", "999", "748727"));
        assertThat(r.notFound()).containsExactly("999");
        assertThat(r.rows()).hasSize(1);
        var row = r.rows().get(0);
        assertThat(row.dates().get(ShipmentStatus.DISPATCHED)).isEqualTo(Instant.parse("2026-12-15T12:00:00Z"));
        assertThat(row.dates().get(ShipmentStatus.IN_SCAN)).isEqualTo(Instant.parse("2026-12-16T06:00:00Z"));
        assertThat(row.dates().get(ShipmentStatus.DELIVERED)).isNull();
    }

    @Test
    @DisplayName("a new inscan date is a new timeline entry; the old one is superseded, not edited")
    void redatesByAppending() {
        Instant at = Instant.parse("2026-12-16T03:30:00Z");
        var out = service.save(List.of(new ShipmentCorrectionService.Change(shipment.getId(), null, null,
                Map.of(ShipmentStatus.IN_SCAN, at))), "Scanned late in the system");

        assertThat(out.get(0).ok()).isTrue();
        ArgumentCaptor<ShipmentStatusHistory> saved = ArgumentCaptor.forClass(ShipmentStatusHistory.class);
        verify(history).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(saved.getValue().getChangedAt()).isEqualTo(at);
        assertThat(saved.getValue().isDateCorrection()).isTrue();
        verify(history).supersedeStep(COMPANY, shipment.getId(), ShipmentStatus.IN_SCAN, saved.getValue().getId());
        assertThat(timeline.get(1).getChangedAt()).isEqualTo(Instant.parse("2026-12-16T06:00:00Z"));
    }

    @Test
    @DisplayName("the booked date is set on the shipment")
    void bookingDate() {
        service.save(List.of(new ShipmentCorrectionService.Change(shipment.getId(), null, LocalDate.parse("2026-12-14"), null)), "Wrong date");
        assertThat(shipment.getBookingDate()).isEqualTo(LocalDate.parse("2026-12-14"));
        verify(shipments).save(shipment);
    }

    @Test
    @DisplayName("a future date, or a step the shipment never reached, refuses that row only")
    void refusals() {
        var out = service.save(List.of(
                new ShipmentCorrectionService.Change(shipment.getId(), null, null, Map.of(ShipmentStatus.IN_SCAN, NOW.plusSeconds(3600))),
                new ShipmentCorrectionService.Change(shipment.getId(), null, null, Map.of(ShipmentStatus.DELIVERED, NOW.minusSeconds(3600)))),
                "fix");
        assertThat(out.get(0).ok()).isFalse();
        assertThat(out.get(0).message()).contains("future");
        assertThat(out.get(1).ok()).isFalse();
        assertThat(out.get(1).message()).contains("no Delivered step");
        verify(history, never()).save(any());
    }

    @Test
    @DisplayName("a new delivered date is also written to the delivery record")
    void deliveredAlsoOnAssignment() {
        timeline.add(step(ShipmentStatus.DELIVERED, "2026-12-16T15:00:00Z"));
        DeliveryAssignment a = new DeliveryAssignment();
        a.setDeliveredAt(Instant.parse("2026-12-16T15:00:00Z"));
        when(assignments.findByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(a));
        Instant at = Instant.parse("2026-12-16T11:00:00Z");
        service.save(List.of(new ShipmentCorrectionService.Change(shipment.getId(), null, null, Map.of(ShipmentStatus.DELIVERED, at))), "fix");
        assertThat(a.getDeliveredAt()).isEqualTo(at);
        verify(assignments).save(a);
    }

    @Test
    @DisplayName("a status change goes through Manual Status Override with the reason")
    void statusViaOverride() {
        when(shipmentService.overrideStatus(eq(shipment.getId()), any())).thenAnswer(i -> {
            shipment.setStatus(ShipmentStatus.DELIVERED);
            return new ShipmentService.OverrideStatusResult(shipment, false, "No money side effect ran.");
        });
        var out = service.save(List.of(new ShipmentCorrectionService.Change(shipment.getId(), ShipmentStatus.DELIVERED, null, null)), "Delivered, not updated");
        ArgumentCaptor<ShipmentService.OverrideStatusCommand> cmd = ArgumentCaptor.forClass(ShipmentService.OverrideStatusCommand.class);
        verify(shipmentService).overrideStatus(eq(shipment.getId()), cmd.capture());
        assertThat(cmd.getValue().targetStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(cmd.getValue().reason()).isEqualTo("Delivered, not updated");
        assertThat(out.get(0).message()).contains("No money side effect ran.");
    }

    @Test
    @DisplayName("a reason is required")
    void reasonRequired() {
        assertThatThrownBy(() -> service.save(List.of(new ShipmentCorrectionService.Change(shipment.getId(), null, null, null)), " "))
                .isInstanceOf(BusinessRuleException.class);
    }
}
