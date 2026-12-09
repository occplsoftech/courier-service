package com.courier.modules.tracking.application;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** The rules that turn a person's Ins and Outs of one day into their attendance. Every page and file uses these. */
public final class AttendanceCalculator {

    public static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    public enum Status { PRESENT, ABSENT, WEEKLY_OFF, /** Nothing to say: today before In, a future day, or before counting started. */ NONE }

    /** @param countFrom nobody is absent before this day */
    public record Rules(LocalTime shiftStart, Set<DayOfWeek> weeklyOff, LocalDate countFrom) { }

    /** @param auto closed after 16 h because Out was never marked, so {@code out} is not a real time */
    public record Mark(UUID id, Instant in, Instant out, boolean auto, String inPlace, String outPlace,
                       Integer distanceM, Integer waitingSeconds) {

        Instant realOut() {
            return auto ? null : out;
        }
    }

    /** Null figures are unknown or do not apply. {@code marks} are oldest first. */
    public record Day(LocalDate date, Status status, List<Mark> marks, Instant firstIn, Instant lastOut,
                      Long workedSeconds, Long lateSeconds, Integer waitingSeconds, Integer distanceM,
                      boolean notMarkedOut) { }

    private AttendanceCalculator() {
    }

    /** A session belongs to the Indian day of its In, also when it passes midnight. */
    public static LocalDate dayOf(Instant in) {
        return in.atZone(INDIA).toLocalDate();
    }

    /** @param marks the sessions whose In is on {@code date}, in any order */
    public static Day day(LocalDate date, LocalDate today, List<Mark> marks, Rules rules) {
        boolean off = rules.weeklyOff().contains(date.getDayOfWeek());
        if (marks.isEmpty()) {
            Status status = date.isBefore(rules.countFrom()) ? Status.NONE
                    : off ? Status.WEEKLY_OFF
                    : date.isBefore(today) ? Status.ABSENT : Status.NONE;
            return new Day(date, status, List.of(), null, null, null, null, null, null, false);
        }
        List<Mark> sorted = marks.stream().sorted(Comparator.comparing(Mark::in)).toList();
        Instant firstIn = sorted.get(0).in();
        long worked = 0;
        boolean known = false;
        for (Mark m : sorted) {
            if (m.realOut() != null) {
                worked += Duration.between(m.in(), m.out()).toSeconds();
                known = true;
            }
        }
        // Whole minutes, as shown: 9:00:40 is on time for 9:00.
        long late = Duration.between(date.atTime(rules.shiftStart()).atZone(INDIA).toInstant(), firstIn).toMinutes() * 60;
        return new Day(date, Status.PRESENT, sorted, firstIn, sorted.get(sorted.size() - 1).realOut(),
                known ? worked : null, !off && late > 0 ? late : null,
                sum(sorted.stream().map(Mark::waitingSeconds).toList()),
                sum(sorted.stream().map(Mark::distanceM).toList()),
                sorted.stream().anyMatch(Mark::auto));
    }

    private static Integer sum(List<Integer> values) {
        return values.stream().filter(Objects::nonNull).reduce(Integer::sum).orElse(null);
    }
}
