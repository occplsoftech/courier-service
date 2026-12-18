package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.forwarding.shipway.domain.ShipwayOutcome;
import com.courier.modules.forwarding.shipway.domain.ShipwayReportTotals;
import com.courier.modules.forwarding.shipway.domain.ShipwayTracking;
import com.courier.modules.forwarding.shipway.domain.ShipwayTrackingRepository;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ShipwayReportServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private final ShipwayTrackingRepository repo = mock(ShipwayTrackingRepository.class);
    private final ShipwayReportService service = new ShipwayReportService(repo);

    @Test
    void indianDaysBecomeInstantWindowAndRowsCarryState() {
        ShipwayTracking t = new ShipwayTracking();
        t.setShipmentId(UUID.randomUUID());
        t.setOrderId("706696");
        t.setAwb("1737738525");
        t.setCourier("Shree Anjani");
        t.setDrsNumber("DRS000704");
        t.setPushError("Shipway sent an empty answer.");
        t.setCreatedAt(Instant.parse("2026-12-15T06:00:00Z"));
        Instant from = Instant.parse("2026-12-14T18:30:00Z");
        Instant to = Instant.parse("2026-12-16T18:30:00Z");
        when(repo.report(eq(COMPANY), eq(from), eq(to), isNull(), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(t), PageRequest.of(0, 50), 1));
        when(repo.reportTotals(COMPANY, from, to, null)).thenReturn(new ShipwayReportTotals(1, 0, 1, 0, 0, 0));

        var r = service.report(COMPANY, LocalDate.parse("2026-12-15"), LocalDate.parse("2026-12-16"), " ", null, null,
                PageRequest.of(0, 50));

        assertThat(r.totals().errors()).isEqualTo(1);
        assertThat(r.rows().content()).hasSize(1);
        var row = r.rows().content().get(0);
        assertThat(row.state()).isEqualTo("ERROR");
        assertThat(row.orderId()).isEqualTo("706696");
        assertThat(row.awb()).isEqualTo("1737738525");
        assertThat(row.pushError()).isEqualTo("Shipway sent an empty answer.");
    }

    @Test
    void stateOfRows() {
        ShipwayTracking t = new ShipwayTracking();
        assertThat(ShipwayReportService.state(t)).isEqualTo("WAITING");
        t.setRegisteredAt(Instant.now());
        assertThat(ShipwayReportService.state(t)).isEqualTo("TRACKING");
        t.setStoppedReason("DELIVERED");
        t.setOutcome(ShipwayOutcome.DELIVERED);
        assertThat(ShipwayReportService.state(t)).isEqualTo("STOPPED");
        t.setPushError("x");
        // A stopped row is no longer tracked: an error left from before it stopped is history, not an open error.
        assertThat(ShipwayReportService.state(t)).isEqualTo("STOPPED");
        t.setStoppedReason(null);
        assertThat(ShipwayReportService.state(t)).isEqualTo("ERROR");
    }

    @Test
    void searchIsTrimmedAndStateUpperCased() {
        when(repo.report(any(), any(), any(), eq("706696"), eq(ShipwayOutcome.RTO), eq("TRACKING"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        when(repo.reportTotals(any(), any(), any(), eq("706696"))).thenReturn(new ShipwayReportTotals(0, 0, 0, 0, 0, 0));

        service.report(COMPANY, LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-01"), " 706696 ", ShipwayOutcome.RTO,
                "tracking", PageRequest.of(0, 20));

        verify(repo).report(eq(COMPANY), eq(Instant.parse("2026-11-30T18:30:00Z")), eq(Instant.parse("2026-12-01T18:30:00Z")),
                eq("706696"), eq(ShipwayOutcome.RTO), eq("TRACKING"), any(Pageable.class));
    }

    @Test
    void rejectsBadInput() {
        assertThatThrownBy(() -> service.report(COMPANY, LocalDate.parse("2026-12-10"), LocalDate.parse("2026-12-01"), null, null,
                null, PageRequest.of(0, 20))).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.report(COMPANY, LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-01"), null, null,
                null, PageRequest.of(0, 20))).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.report(COMPANY, LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-01"), null, null,
                "BOGUS", PageRequest.of(0, 20))).isInstanceOf(BusinessRuleException.class);
    }
}
