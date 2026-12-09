package com.courier.modules.tracking.api.dto;

import com.courier.shared.api.PageResponse;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Totals cover every row of the filter, not only this page. */
public record AttendanceReportResponse(Totals totals, PageResponse<Row> rows) {

    /**
     * @param notIn today's people who have not come In yet
     * @param early rows whose last Out was before the shift end
     */
    public record Totals(int present, int absent, int late, int notIn, int notMarkedOut, int early) { }

    /** @param status PRESENT, ABSENT, WEEKLY_OFF, or NONE for someone not In yet today */
    public record Row(UUID userId, LocalDate date, String name, String employeeId, String branch, String department,
                      String status, Instant in, Instant out, Long workedMinutes, Long lateMinutes,
                      Long earlyMinutes, Long overtimeMinutes, Long waitingMinutes, BigDecimal distanceKm, boolean notMarkedOut, int sessions) { }
}
