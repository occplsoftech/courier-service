package com.courier.modules.tracking.api.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * The caller's own month.
 *
 * @param open        the session they are In on, of any day; absent when Out
 * @param viaDuty     In and Out are their duty in the app, which needs the phone's location
 * @param canSeeStaff whether the staff list and the report are open to them
 */
public record MyAttendanceResponse(YearMonth month, LocalDate today, @JsonFormat(pattern = "HH:mm") LocalTime shiftStart,
                                   @JsonFormat(pattern = "HH:mm") LocalTime shiftEnd,
                                   boolean viaDuty, boolean canSeeStaff, OpenSession open, Totals totals, List<Day> days) {

    /** How late the person was is on the day's row: this may be a second In, after a break. */
    public record OpenSession(UUID id, Instant in, String inPlace) { }

    /** @param early days the last Out was before the shift end */
    public record Totals(int present, int absent, int late, long workedMinutes, int early, long overtimeMinutes) { }

    /** @param status PRESENT, ABSENT, WEEKLY_OFF or NONE */
    public record Day(LocalDate date, String status, Instant in, Instant out, Long workedMinutes, Long lateMinutes,
                      Long earlyMinutes, Long overtimeMinutes, boolean notMarkedOut, List<InOut> marks) { }

    public record InOut(Instant in, Instant out, String inPlace, String outPlace, boolean notMarkedOut) { }
}
