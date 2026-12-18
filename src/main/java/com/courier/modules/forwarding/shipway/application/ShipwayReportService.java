package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.forwarding.shipway.domain.ShipwayOutcome;
import com.courier.modules.forwarding.shipway.domain.ShipwayReportTotals;
import com.courier.modules.forwarding.shipway.domain.ShipwayTracking;
import com.courier.modules.forwarding.shipway.domain.ShipwayTrackingRepository;
import com.courier.shared.api.PageResponse;
import com.courier.shared.exception.BusinessRuleException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Shipway report: every shipment handed to Shipway in a date range, whether Shipway accepted it, its latest partner status,
 * and what that status did to our shipment.
 */
@Service
@RequiredArgsConstructor
public class ShipwayReportService {

    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    static final int MAX_DAYS = 93;
    private static final Set<String> STATES = Set.of("WAITING", "TRACKING", "STOPPED", "ERROR");

    private final ShipwayTrackingRepository trackings;

    public record Row(UUID id, UUID shipmentId, String orderId, String awb, String courier, String drsNumber, Instant handedAt,
                      Instant registeredAt, String pushError, String statusCode, String statusText, String statusAt,
                      Instant checkedAt, Instant nextCheckAt, ShipwayOutcome outcome, String stoppedReason, String state) {
        static Row of(ShipwayTracking t) {
            return new Row(t.getId(), t.getShipmentId(), t.getOrderId(), t.getAwb(), t.getCourier(), t.getDrsNumber(),
                    t.getCreatedAt(), t.getRegisteredAt(), t.getPushError(), t.getStatusCode(), t.getStatusText(), t.getStatusAt(),
                    t.getCheckedAt(), t.getNextCheckAt(), t.getOutcome(), t.getStoppedReason(), ShipwayReportService.state(t));
        }
    }

    public record Report(LocalDate from, LocalDate to, ShipwayReportTotals totals, PageResponse<Row> rows) {
    }

    /** ERROR when the push or our update failed, STOPPED when no longer asked about, TRACKING once Shipway accepted it, else WAITING. */
    static String state(ShipwayTracking t) {
        // A stopped row is no longer tracked: an error left from before it stopped is history, not an open error.
        if (t.getStoppedReason() != null) return "STOPPED";
        if (t.getPushError() != null) return "ERROR";
        return t.getRegisteredAt() != null ? "TRACKING" : "WAITING";
    }

    @Transactional(readOnly = true)
    public Report report(UUID companyId, LocalDate from, LocalDate to, String q, ShipwayOutcome outcome, String state,
                         Pageable page) {
        if (from.isAfter(to)) {
            throw new BusinessRuleException("From date must be on or before To date.");
        }
        if (ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
            throw new BusinessRuleException("Pick at most " + MAX_DAYS + " days.");
        }
        String st = state == null || state.isBlank() ? null : state.trim().toUpperCase(Locale.ROOT);
        if (st != null && !STATES.contains(st)) {
            throw new BusinessRuleException("Unknown state: " + state.trim() + ".");
        }
        String search = q == null || q.isBlank() ? null : q.trim();
        Instant start = from.atStartOfDay(INDIA).toInstant();
        Instant end = to.plusDays(1).atStartOfDay(INDIA).toInstant();
        var rows = trackings.report(companyId, start, end, search, outcome, st, page);
        return new Report(from, to, trackings.reportTotals(companyId, start, end, search), PageResponse.from(rows, Row::of));
    }
}
