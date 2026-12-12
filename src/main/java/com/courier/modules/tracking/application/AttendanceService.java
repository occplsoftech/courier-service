package com.courier.modules.tracking.application;

import com.courier.modules.tracking.api.dto.AttendanceReportResponse;
import com.courier.modules.tracking.api.dto.AttendanceSettingsDto;
import com.courier.modules.tracking.api.dto.MyAttendanceResponse;
import com.courier.modules.tracking.api.dto.ShiftDto;
import com.courier.modules.tracking.application.AttendanceCalculator.Day;
import com.courier.modules.tracking.application.AttendanceCalculator.Mark;
import com.courier.modules.tracking.application.AttendanceCalculator.Rules;
import com.courier.modules.tracking.application.AttendanceCalculator.Status;
import com.courier.modules.tracking.domain.AttendanceSettings;
import com.courier.modules.tracking.domain.AttendanceSettingsRepository;
import com.courier.modules.tracking.domain.AttendanceStaffPort;
import com.courier.modules.tracking.domain.AttendanceStaffPort.Person;
import com.courier.modules.tracking.domain.DutySession;
import com.courier.modules.tracking.domain.DutySessionRepository;
import com.courier.shared.api.PageResponse;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** A person's own month, the attendance of a manager's people, and the settings behind both. */
@Service
public class AttendanceService {

    static final int MAX_DAYS = 31;
    static final int MAX_PAGE = 200;
    static final String READ = "ATTENDANCE_READ";

    /** One person on one day: a line of the report. */
    public record Line(Person person, Day day) { }

    public record Filter(LocalDate from, LocalDate to, UUID branchId, UUID departmentId, String search) { }

    /**
     * Narrows the report's lines after its totals are counted, so the cards keep their numbers: the card picked
     * ({@code show}) and the column filters of the table, as in Excel. Every part optional; text matches anywhere,
     * case ignored.
     *
     * @param show       PRESENT, ABSENT, LATE, EARLY (left early), NOT_IN (not In yet) or NOT_MARKED_OUT
     * @param status     the Attendance column: PRESENT, ABSENT, WEEKLY_OFF or NONE (not In yet)
     * @param name       the name or employee ID
     */
    public record Narrow(String show, LocalDate date, String name, String branch, String department, String status) {
        public static final Narrow NONE = new Narrow(null, null, null, null, null, null);
    }

    private final DutyService dutyService;
    private final DutySessionRepository sessions;
    private final AttendanceSettingsRepository settingsRepository;
    private final AttendanceStaffPort staffPort;
    private final Clock clock;

    @Autowired
    public AttendanceService(DutyService dutyService, DutySessionRepository sessions,
                             AttendanceSettingsRepository settingsRepository, AttendanceStaffPort staffPort) {
        this(dutyService, sessions, settingsRepository, staffPort, Clock.systemUTC());
    }

    /** Test seam: an injectable clock. */
    AttendanceService(DutyService dutyService, DutySessionRepository sessions,
                      AttendanceSettingsRepository settingsRepository, AttendanceStaffPort staffPort, Clock clock) {
        this.dutyService = dutyService;
        this.sessions = sessions;
        this.settingsRepository = settingsRepository;
        this.staffPort = staffPort;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public MyAttendanceResponse myMonth(YearMonth month) {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        Person me = caller.companyId() == null ? null
                : staffPort.person(caller.companyId(), caller.userId()).orElse(null);
        if (me == null) {
            throw new ForbiddenException("Attendance is for company staff.");
        }
        LocalDate today = today();
        YearMonth wanted = month == null ? YearMonth.from(today) : month;
        Rules rules = rules(settings(caller.companyId()), me);
        Map<LocalDate, List<Mark>> marks = sessions
                .findStartedBetween(caller.companyId(), me.id(), startOf(wanted.atDay(1)), startOf(wanted.plusMonths(1).atDay(1)))
                .stream().map(AttendanceService::mark)
                .collect(Collectors.groupingBy(m -> AttendanceCalculator.dayOf(m.in())));
        List<Day> days = wanted.atDay(1).datesUntil(wanted.plusMonths(1).atDay(1))
                .map(d -> AttendanceCalculator.day(d, today, marks.getOrDefault(d, List.of()), rules)).toList();

        MyAttendanceResponse.OpenSession open = dutyService.openSession(caller.companyId(), me.id())
                .map(s -> new MyAttendanceResponse.OpenSession(s.getId(), s.getStartedAt(),
                        place(s.getInAddress(), s.getInLat(), s.getInLng()))).orElse(null);
        return new MyAttendanceResponse(wanted, today, rules.shiftStart(), rules.shiftEnd(), caller.isRider(),
                caller.permissions() != null && caller.permissions().contains(READ), open,
                new MyAttendanceResponse.Totals(count(days, Status.PRESENT), count(days, Status.ABSENT),
                        (int) days.stream().filter(d -> d.lateSeconds() != null).count(),
                        seconds(days, Day::workedSeconds) / 60,
                        (int) days.stream().filter(d -> d.earlySeconds() != null).count(),
                        seconds(days, Day::overtimeSeconds) / 60),
                days.stream().map(AttendanceService::toMyDay).toList(), clock.instant());
    }

    @Transactional(readOnly = true)
    public AttendanceReportResponse report(Filter filter, int page, int size) {
        return report(filter, Narrow.NONE, page, size);
    }

    /** The report, its rows narrowed; the totals are those of the whole filter. */
    @Transactional(readOnly = true)
    public AttendanceReportResponse report(Filter filter, Narrow narrow, int page, int size) {
        List<Line> lines = lines(filter);
        LocalDate today = today();
        if (today.equals(filter.from()) && today.equals(filter.to())) {
            // Today's list is read to see who is missing: not In first, then late, then the others, each by name.
            lines = lines.stream().sorted(Comparator.comparingInt((Line l) ->
                    l.day().status() != Status.PRESENT ? 0 : l.day().lateSeconds() != null ? 1 : 2)
                    .thenComparing(l -> l.person().name(), String.CASE_INSENSITIVE_ORDER)).toList();
        }
        List<Day> days = lines.stream().map(Line::day).toList();
        lines = narrow(lines, narrow);
        PageRequest request = PageRequest.of(Math.max(0, page), Math.clamp(size, 1, MAX_PAGE));
        int start = (int) Math.min(request.getOffset(), lines.size());
        List<AttendanceReportResponse.Row> rows = lines.subList(start, Math.min(start + request.getPageSize(), lines.size()))
                .stream().map(AttendanceService::toRow).toList();
        return new AttendanceReportResponse(
                new AttendanceReportResponse.Totals(count(days, Status.PRESENT), count(days, Status.ABSENT),
                        (int) days.stream().filter(d -> d.lateSeconds() != null).count(), count(days, Status.NONE),
                        (int) days.stream().filter(Day::notMarkedOut).count(),
                        (int) days.stream().filter(d -> d.earlySeconds() != null).count()),
                PageResponse.from(new PageImpl<>(rows, request, lines.size())));
    }

    /** The lines that pass {@code n}, in the same order. */
    public static List<Line> narrow(List<Line> lines, Narrow n) {
        if (n == null) {
            return lines;
        }
        String show = upper(n.show());
        String status = upper(n.status());
        return lines.stream().filter(l -> {
            Day d = l.day();
            Person p = l.person();
            boolean card = show == null || switch (show) {
                case "PRESENT" -> d.status() == Status.PRESENT;
                case "ABSENT" -> d.status() == Status.ABSENT;
                case "LATE" -> d.lateSeconds() != null;
                case "EARLY" -> d.earlySeconds() != null;
                case "NOT_IN" -> d.status() == Status.NONE;
                case "NOT_MARKED_OUT" -> d.notMarkedOut();
                default -> true;
            };
            return card
                    && (n.date() == null || n.date().equals(d.date()))
                    && (status == null || d.status().name().equals(status))
                    && (has(p.name(), n.name()) || has(p.employeeId(), n.name()))
                    && has(p.placeName(), n.branch())
                    && has(p.department(), n.department());
        }).toList();
    }

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(java.util.Locale.ROOT);
    }

    /** True when {@code part} is blank or found in {@code value}, case ignored. */
    private static boolean has(String value, String part) {
        if (part == null || part.isBlank()) {
            return true;
        }
        return value != null && value.toLowerCase(java.util.Locale.ROOT).contains(part.trim().toLowerCase(java.util.Locale.ROOT));
    }

    /** Every line of the filter the caller may see, by day, place and name. */
    @Transactional(readOnly = true)
    public List<Line> lines(Filter filter) {
        AuthenticatedUser caller = requireReader();
        LocalDate from = filter.from();
        LocalDate to = filter.to();
        if (from == null || to == null || from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
            throw new BusinessRuleException(ErrorCode.VALIDATION_FAILED, "Choose at most %d days.".formatted(MAX_DAYS));
        }
        UUID place = filter.branchId();
        if (!caller.hasRole(Roles.COMPANY_ADMIN)) {
            UUID own = staffPort.placeOf(caller.companyId(), caller.userId()).orElse(null);
            if (own == null) {
                return List.of();
            }
            if (place != null && !place.equals(own)) {
                throw new ResourceNotFoundException("Branch", place);
            }
            place = own;
        }
        String search = filter.search() == null ? "" : filter.search().trim().toLowerCase(Locale.ROOT);
        List<Person> people = staffPort.staff(caller.companyId(), place).stream()
                .filter(p -> filter.departmentId() == null || filter.departmentId().equals(p.departmentId()))
                .filter(p -> search.isEmpty() || contains(p.name(), search) || contains(p.employeeId(), search)).toList();

        Map<UUID, Map<LocalDate, List<Mark>>> marks = sessions
                .findStartedBetween(caller.companyId(), null, startOf(from), startOf(to.plusDays(1))).stream()
                .collect(Collectors.groupingBy(DutySessionRepository.InOut::userId,
                        Collectors.groupingBy(s -> AttendanceCalculator.dayOf(s.startedAt()),
                                Collectors.mapping(AttendanceService::mark, Collectors.toList()))));
        AttendanceSettings settings = settings(caller.companyId());
        Map<UUID, Rules> rules = people.stream().collect(Collectors.toMap(Person::id, p -> rules(settings, p)));
        LocalDate today = today();
        List<Line> lines = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to) && !d.isAfter(today); d = d.plusDays(1)) {
            for (Person p : people) {
                List<Mark> of = marks.getOrDefault(p.id(), Map.of()).getOrDefault(d, List.of());
                // Without an In there is a line only for someone who should have come: not before they count, not once disabled.
                if (!of.isEmpty() || (p.active() && !d.isBefore(rules.get(p.id()).countFrom()))) {
                    lines.add(new Line(p, AttendanceCalculator.day(d, today, of, rules.get(p.id()))));
                }
            }
        }
        return lines;
    }

    public String companyName() {
        return staffPort.companyName(requireReader().companyId());
    }

    @Transactional(readOnly = true)
    public AttendanceSettingsDto settings() {
        return dto(settings(requireReader().companyId()));
    }

    /** An absent shift end keeps the current one. */
    @Transactional
    public AttendanceSettingsDto updateSettings(AttendanceSettingsDto wanted) {
        AttendanceSettings s = settings(requireAdmin().companyId());
        LocalTime end = wanted.shiftEnd() != null ? wanted.shiftEnd() : s.getShiftEnd();
        requireLength(wanted.shiftStart(), end);
        s.setShiftStart(wanted.shiftStart());
        s.setShiftEnd(end);
        s.setWeeklyOffDays(wanted.weeklyOff());
        settingsRepository.save(s);
        return dto(s);
    }

    @Transactional(readOnly = true)
    public ShiftDto shift(UUID userId) {
        Person p = requirePerson(requireAdmin(), userId);
        return new ShiftDto(p.shiftStart(), p.shiftEnd(), p.weeklyOff());
    }

    /** Each absent value = the company's. */
    @Transactional
    public void updateShift(UUID userId, ShiftDto shift) {
        AuthenticatedUser caller = requireAdmin();
        requirePerson(caller, userId);
        AttendanceSettings company = settings(caller.companyId());
        requireLength(shift.shiftStart() != null ? shift.shiftStart() : company.getShiftStart(),
                shift.shiftEnd() != null ? shift.shiftEnd() : company.getShiftEnd());
        staffPort.setShift(caller.companyId(), userId, shift.shiftStart(), shift.shiftEnd(),
                shift.weeklyOff() == null ? null : Set.copyOf(shift.weeklyOff()));
    }

    // ------------------------------------------------------------------ helpers

    private static void requireLength(LocalTime start, LocalTime end) {
        if (start.equals(end)) {
            throw new BusinessRuleException(ErrorCode.VALIDATION_FAILED, "The shift cannot end at the time it starts.");
        }
    }

    private static AttendanceSettingsDto dto(AttendanceSettings s) {
        return new AttendanceSettingsDto(s.getShiftStart(), s.getShiftEnd(), s.weeklyOffDays());
    }

    private static long seconds(List<Day> days, Function<Day, Long> figure) {
        return days.stream().map(figure).filter(Objects::nonNull).mapToLong(Long::longValue).sum();
    }

    private Person requirePerson(AuthenticatedUser caller, UUID userId) {
        return staffPort.person(caller.companyId(), userId).orElseThrow(() -> new ResourceNotFoundException("User", userId));
    }

    private static AuthenticatedUser requireReader() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.companyId() == null) {
            throw new ForbiddenException("A company is required.");
        }
        return caller;
    }

    private static AuthenticatedUser requireAdmin() {
        AuthenticatedUser caller = requireReader();
        if (!caller.hasRole(Roles.COMPANY_ADMIN)) {
            throw new ForbiddenException("Only a company admin changes shift times.");
        }
        return caller;
    }

    /** The stored row, or a new one with the defaults. */
    private AttendanceSettings settings(UUID companyId) {
        return settingsRepository.findByCompanyId(companyId).orElseGet(AttendanceSettings::new);
    }

    private static Rules rules(AttendanceSettings s, Person p) {
        LocalDate from = s.getCountFrom() != null && s.getCountFrom().isAfter(p.countFrom()) ? s.getCountFrom() : p.countFrom();
        return new Rules(p.shiftStart() != null ? p.shiftStart() : s.getShiftStart(),
                p.shiftEnd() != null ? p.shiftEnd() : s.getShiftEnd(),
                p.weeklyOff() != null ? p.weeklyOff() : s.weeklyOffDays(), from);
    }

    private static Mark mark(DutySessionRepository.InOut s) {
        return new Mark(s.id(), s.startedAt(), s.endedAt(), DutySession.END_AUTO.equals(s.endReason()),
                place(s.inAddress(), s.inLat(), s.inLng()), place(s.outAddress(), s.outLat(), s.outLng()),
                s.distanceM(), s.waitingSeconds());
    }

    /** The address, or the coordinates until it is known. */
    private static String place(String address, BigDecimal lat, BigDecimal lng) {
        return address != null ? address : lat == null ? null : lat.toPlainString() + ", " + lng.toPlainString();
    }

    private static MyAttendanceResponse.Day toMyDay(Day d) {
        return new MyAttendanceResponse.Day(d.date(), d.status().name(), d.firstIn(), d.lastOut(),
                minutes(d.workedSeconds()), minutes(d.lateSeconds()), minutes(d.earlySeconds()),
                minutes(d.overtimeSeconds()), d.notMarkedOut(),
                d.marks().stream().map(m -> new MyAttendanceResponse.InOut(m.in(), m.realOut(), m.inPlace(),
                        m.auto() ? null : m.outPlace(), m.auto())).toList());
    }

    private static AttendanceReportResponse.Row toRow(Line l) {
        Day d = l.day();
        Person p = l.person();
        return new AttendanceReportResponse.Row(p.id(), d.date(), p.name(), p.employeeId(), p.placeName(), p.department(),
                d.status().name(), d.firstIn(), d.lastOut(), minutes(d.workedSeconds()), minutes(d.lateSeconds()),
                minutes(d.earlySeconds()), minutes(d.overtimeSeconds()), d.waitingSeconds() == null ? null : d.waitingSeconds() / 60L, km(d.distanceM()), d.notMarkedOut(),
                d.marks().size());
    }

    static BigDecimal km(Integer metres) {
        return metres == null ? null : BigDecimal.valueOf(metres).divide(BigDecimal.valueOf(1000), 1, RoundingMode.HALF_UP);
    }

    private static Long minutes(Long seconds) {
        return seconds == null ? null : seconds / 60;
    }

    private static int count(List<Day> days, Status status) {
        return (int) days.stream().filter(d -> d.status() == status).count();
    }

    private static boolean contains(String value, String search) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(search);
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(AttendanceCalculator.INDIA));
    }

    private static Instant startOf(LocalDate day) {
        return day.atStartOfDay(AttendanceCalculator.INDIA).toInstant();
    }
}
