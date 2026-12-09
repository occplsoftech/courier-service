package com.courier.modules.tracking.application;

import com.courier.modules.tracking.application.AttendanceCalculator.Day;
import com.courier.modules.tracking.application.AttendanceCalculator.Mark;
import com.courier.modules.tracking.application.AttendanceCalculator.Rules;
import com.courier.modules.tracking.application.AttendanceCalculator.Status;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AttendanceCalculatorTest {

    private static final LocalDate FRI = LocalDate.of(2026, 12, 4);
    private static final LocalDate SUN = LocalDate.of(2026, 12, 6);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
    private static final Rules RULES = new Rules(LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(DayOfWeek.SUNDAY),
            LocalDate.of(2026, 12, 1));

    private static Instant ist(LocalDate d, String time) {
        return LocalDateTime.of(d, LocalTime.parse(time)).atZone(ZoneId.of("Asia/Kolkata")).toInstant();
    }

    private static Mark mark(LocalDate d, String in, String out) {
        return new Mark(UUID.randomUUID(), ist(d, in), out == null ? null : ist(d, out), false, null, null, null, null);
    }

    private static Mark forgotten(LocalDate d, String in) {
        return new Mark(UUID.randomUUID(), ist(d, in), ist(d, in).plusSeconds(16 * 3600), true, null, null, null, null);
    }

    private static Day day(LocalDate d, Mark... marks) {
        return AttendanceCalculator.day(d, TODAY, List.of(marks), RULES);
    }

    @Test
    void presentLateAndHoursAsInTheSampleReport() {
        Day d = day(FRI, mark(FRI, "10:30:00", "19:55:00"));
        assertThat(d.status()).isEqualTo(Status.PRESENT);
        assertThat(d.workedSeconds()).isEqualTo(9 * 3600 + 25 * 60);
        assertThat(d.lateSeconds()).isEqualTo(90 * 60);
        assertThat(d.notMarkedOut()).isFalse();
    }

    @Test
    void onTimeOrWithinTheFirstMinuteIsNotLate() {
        assertThat(day(FRI, mark(FRI, "08:55:00", "18:00:00")).lateSeconds()).isNull();
        assertThat(day(FRI, mark(FRI, "09:00:40", "18:00:00")).lateSeconds()).isNull();
    }

    @Test
    void weeklyOffIsNeitherAbsentNorLate() {
        assertThat(day(SUN).status()).isEqualTo(Status.WEEKLY_OFF);
        Day worked = day(SUN, mark(SUN, "11:00:00", "13:00:00"));
        assertThat(worked.status()).isEqualTo(Status.PRESENT);
        assertThat(worked.lateSeconds()).isNull();
    }

    @Test
    void comingWeeklyOffsShowInTheCalendar() {
        assertThat(day(SUN.plusDays(7)).status()).isEqualTo(Status.WEEKLY_OFF);
    }

    @Test
    void absentOnlyOnPastDaysThatCount() {
        assertThat(day(FRI).status()).isEqualTo(Status.ABSENT);
        assertThat(day(TODAY).status()).isEqualTo(Status.NONE);
        assertThat(day(TODAY.plusDays(1)).status()).isEqualTo(Status.NONE);
        assertThat(day(LocalDate.of(2026, 11, 30)).status()).isEqualTo(Status.NONE);
    }

    @Test
    void anInBeforeCountingStartedStillShows() {
        LocalDate early = LocalDate.of(2026, 11, 30);
        assertThat(day(early, mark(early, "09:00:00", "18:00:00")).status()).isEqualTo(Status.PRESENT);
    }

    @Test
    void breakBetweenTwoSessionsIsNotWork() {
        Day d = day(FRI, mark(FRI, "14:00:00", "18:00:00"), mark(FRI, "09:10:00", "13:00:00"));
        assertThat(d.firstIn()).isEqualTo(ist(FRI, "09:10:00"));
        assertThat(d.lastOut()).isEqualTo(ist(FRI, "18:00:00"));
        assertThat(d.workedSeconds()).isEqualTo(3600 * 7 + 50 * 60);
        assertThat(d.lateSeconds()).isEqualTo(600);
    }

    @Test
    void forgottenOutHasNoOutAndNoInventedHours() {
        Day d = day(FRI, forgotten(FRI, "09:00:00"));
        assertThat(d.lastOut()).isNull();
        assertThat(d.workedSeconds()).isNull();
        assertThat(d.notMarkedOut()).isTrue();
    }

    @Test
    void knownHoursStayWhenOnlyTheLastOutWasForgotten() {
        Day d = day(FRI, mark(FRI, "09:00:00", "13:00:00"), forgotten(FRI, "14:00:00"));
        assertThat(d.workedSeconds()).isEqualTo(4 * 3600);
        assertThat(d.lastOut()).isNull();
        assertThat(d.notMarkedOut()).isTrue();
    }

    @Test
    void stillInHasNoOutYetAndIsNotForgotten() {
        Day d = day(TODAY, mark(TODAY, "09:05:00", null));
        assertThat(d.status()).isEqualTo(Status.PRESENT);
        assertThat(d.lastOut()).isNull();
        assertThat(d.notMarkedOut()).isFalse();
        assertThat(d.lateSeconds()).isEqualTo(300);
    }

    @Test
    void sessionBelongsToTheIndianDayOfItsIn() {
        assertThat(AttendanceCalculator.dayOf(Instant.parse("2026-12-03T19:00:00Z"))).isEqualTo(FRI);
        assertThat(AttendanceCalculator.dayOf(Instant.parse("2026-12-03T18:29:59Z"))).isEqualTo(FRI.minusDays(1));
    }

    @Test
    void distanceAndWaitingAreAddedAndStayEmptyForUntrackedPeople() {
        Mark a = new Mark(UUID.randomUUID(), ist(FRI, "09:00:00"), ist(FRI, "10:00:00"), false, null, null, 1200, 300);
        Mark b = new Mark(UUID.randomUUID(), ist(FRI, "11:00:00"), ist(FRI, "12:00:00"), false, null, null, 800, null);
        assertThat(day(FRI, a, b).distanceM()).isEqualTo(2000);
        assertThat(day(FRI, a, b).waitingSeconds()).isEqualTo(300);
        assertThat(day(FRI, mark(FRI, "09:00:00", "18:00:00")).distanceM()).isNull();
    }

    @Test
    void leavingBeforeTheShiftEndIsEarlyGoing() {
        Day d = day(FRI, mark(FRI, "09:00:00", "17:20:00"));
        assertThat(d.earlySeconds()).isEqualTo(40 * 60);
        assertThat(d.overtimeSeconds()).isNull();
        assertThat(day(FRI, mark(FRI, "09:00:00", "17:59:30")).earlySeconds()).isNull();
    }

    @Test
    void stayingAfterTheShiftEndIsOvertime() {
        Day d = day(FRI, mark(FRI, "10:30:00", "19:55:00"));
        assertThat(d.overtimeSeconds()).isEqualTo(115 * 60);
        assertThat(d.earlySeconds()).isNull();
        assertThat(day(FRI, mark(FRI, "09:00:00", "18:00:50")).overtimeSeconds()).isNull();
    }

    @Test
    void onlyTheLastOutOfTheDayCounts() {
        Day d = day(FRI, mark(FRI, "09:00:00", "13:00:00"), mark(FRI, "14:00:00", "18:30:00"));
        assertThat(d.earlySeconds()).isNull();
        assertThat(d.overtimeSeconds()).isEqualTo(30 * 60);
    }

    @Test
    void everyHourWorkedOnAWeeklyOffIsOvertime() {
        Day d = day(SUN, mark(SUN, "11:00:00", "13:00:00"));
        assertThat(d.overtimeSeconds()).isEqualTo(2 * 3600);
        assertThat(d.earlySeconds()).isNull();
    }

    @Test
    void noEarlyOrOvertimeWithoutARealOut() {
        Day forgot = day(FRI, forgotten(FRI, "09:00:00"));
        assertThat(forgot.earlySeconds()).isNull();
        assertThat(forgot.overtimeSeconds()).isNull();
        Day stillIn = day(TODAY, mark(TODAY, "09:00:00", null));
        assertThat(stillIn.earlySeconds()).isNull();
        assertThat(stillIn.overtimeSeconds()).isNull();
    }

    @Test
    void nightShiftEndsTheNextMorning() {
        Rules night = new Rules(LocalTime.of(22, 0), LocalTime.of(6, 0), Set.of(), LocalDate.of(2026, 12, 1));
        Mark m = new Mark(UUID.randomUUID(), ist(FRI, "22:10:00"), ist(FRI.plusDays(1), "05:30:00"), false, null, null, null, null);
        Day d = AttendanceCalculator.day(FRI, TODAY, List.of(m), night);
        assertThat(d.lateSeconds()).isEqualTo(600);
        assertThat(d.earlySeconds()).isEqualTo(30 * 60);
        assertThat(d.overtimeSeconds()).isNull();
        Mark late = new Mark(UUID.randomUUID(), ist(FRI, "22:00:00"), ist(FRI.plusDays(1), "07:00:00"), false, null, null, null, null);
        assertThat(AttendanceCalculator.day(FRI, TODAY, List.of(late), night).overtimeSeconds()).isEqualTo(3600);
    }

    @Test
    void ownWeeklyOffReplacesTheCompanys() {
        Rules mondayOff = new Rules(LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(DayOfWeek.MONDAY), LocalDate.of(2026, 12, 1));
        assertThat(AttendanceCalculator.day(SUN, TODAY, List.of(), mondayOff).status()).isEqualTo(Status.ABSENT);
        assertThat(AttendanceCalculator.day(TODAY.minusDays(1), TODAY, List.of(), mondayOff).status()).isEqualTo(Status.WEEKLY_OFF);
    }
}
