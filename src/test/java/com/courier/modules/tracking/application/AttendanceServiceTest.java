package com.courier.modules.tracking.application;

import com.courier.modules.tracking.api.dto.AttendanceReportResponse;
import com.courier.modules.tracking.api.dto.AttendanceSettingsDto;
import com.courier.modules.tracking.api.dto.MyAttendanceResponse;
import com.courier.modules.tracking.domain.AttendanceSettings;
import com.courier.modules.tracking.domain.AttendanceSettingsRepository;
import com.courier.modules.tracking.domain.AttendanceStaffPort;
import com.courier.modules.tracking.domain.AttendanceStaffPort.Person;
import com.courier.modules.tracking.domain.DutySession;
import com.courier.modules.tracking.domain.DutySessionRepository;
import com.courier.modules.tracking.domain.DutySessionRepository.InOut;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AttendanceServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID ME = UUID.randomUUID();
    private static final UUID PUNE = UUID.randomUUID();
    private static final UUID MUMBAI = UUID.randomUUID();
    /** Tuesday 8 Dec 2026, 13:30 in India. */
    private static final Instant NOW = Instant.parse("2026-12-08T08:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);

    private final DutyService duty = mock(DutyService.class);
    private final DutySessionRepository sessions = mock(DutySessionRepository.class);
    private final AttendanceSettingsRepository settings = mock(AttendanceSettingsRepository.class);
    private final AttendanceStaffPort staff = mock(AttendanceStaffPort.class);
    private final AttendanceService service =
            new AttendanceService(duty, sessions, settings, staff, Clock.fixed(NOW, ZoneOffset.UTC));
    private final List<InOut> stored = new ArrayList<>();

    @BeforeEach
    void setUp() {
        login(Roles.BRANCH_MANAGER);
        when(staff.placeOf(COMPANY, ME)).thenReturn(Optional.of(PUNE));
        when(sessions.findStartedBetween(eq(COMPANY), any(), any(), any())).thenAnswer(i -> stored.stream()
                .filter(s -> i.getArgument(1) == null || s.userId().equals(i.getArgument(1)))
                .filter(s -> !s.startedAt().isBefore(i.getArgument(2)) && s.startedAt().isBefore(i.getArgument(3))).toList());
        when(settings.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void login(String role) {
        AuthenticatedUser p = new AuthenticatedUser(ME, COMPANY, "m@x.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    private static Person person(UUID id, String name, boolean active, LocalTime shift) {
        return new Person(id, name, "E-" + name, PUNE, "Pune", null, "Ops", null, active, active ? "ACTIVE" : "DISABLED",
                null, LocalDate.of(2026, 11, 1), shift);
    }

    private void in(UUID user, String in, String out, String reason) {
        stored.add(new InOut(UUID.randomUUID(), user, Instant.parse(in), out == null ? null : Instant.parse(out), reason,
                new BigDecimal("18.520430"), new BigDecimal("73.856744"), null, null, null, null, null, null));
    }

    private static AttendanceService.Filter days(LocalDate from, LocalDate to) {
        return new AttendanceService.Filter(from, to, null, null, null);
    }

    @Test
    void myMonthHasEveryDayTotalsAndTheOpenSession() {
        when(staff.person(COMPANY, ME)).thenReturn(Optional.of(person(ME, "Asha", true, null)));
        in(ME, "2026-12-04T05:00:00Z", "2026-12-04T14:25:00Z", "USER"); // 10:30 to 19:55
        in(ME, "2026-12-08T03:35:00Z", null, null);                     // 9:05, still In
        DutySession open = new DutySession();
        open.setStartedAt(Instant.parse("2026-12-08T03:35:00Z"));
        open.setInAddress("Shaniwar Peth");
        when(duty.openSession(COMPANY, ME)).thenReturn(Optional.of(open));

        MyAttendanceResponse r = service.myMonth(null);
        assertThat(r.month()).isEqualTo(YearMonth.of(2026, 12));
        assertThat(r.days()).hasSize(31);
        // 1 to 7 Dec without the 4th and Sunday the 6th
        assertThat(r.totals()).isEqualTo(new MyAttendanceResponse.Totals(2, 5, 2, 565));
        assertThat(r.days().get(3).lateMinutes()).isEqualTo(90);
        assertThat(r.days().get(3).marks().get(0).inPlace()).isEqualTo("18.520430, 73.856744");
        assertThat(r.days().get(8).status()).isEqualTo("NONE");
        assertThat(r.days().get(7).lateMinutes()).isEqualTo(5);
        assertThat(r.open().inPlace()).isEqualTo("Shaniwar Peth");
    }

    @Test
    void someoneWhoIsNotStaffHasNoAttendance() {
        when(staff.person(COMPANY, ME)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.myMonth(null)).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void ownShiftBeatsTheCompanys() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        when(staff.staff(COMPANY, PUNE)).thenReturn(List.of(person(a, "A", true, null), person(b, "B", true, LocalTime.of(10, 30))));
        in(a, "2026-12-04T04:55:00Z", "2026-12-04T13:00:00Z", "USER"); // 10:25
        in(b, "2026-12-04T04:55:00Z", "2026-12-04T13:00:00Z", "USER");
        List<AttendanceReportResponse.Row> rows = service
                .report(days(LocalDate.of(2026, 12, 4), LocalDate.of(2026, 12, 4)), 0, 50).rows().content();
        assertThat(rows.get(0).lateMinutes()).isEqualTo(85);
        assertThat(rows.get(1).lateMinutes()).isNull();
    }

    @Test
    void managerSeesOnlyTheirOwnPlace() {
        service.lines(days(TODAY, TODAY));
        verify(staff).staff(COMPANY, PUNE);
        assertThatThrownBy(() -> service.lines(new AttendanceService.Filter(TODAY, TODAY, MUMBAI, null, null)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(staff, never()).staff(COMPANY, MUMBAI);
        verify(staff, never()).staff(COMPANY, null);
    }

    @Test
    void managerWithoutAPlaceSeesNobody() {
        when(staff.placeOf(COMPANY, ME)).thenReturn(Optional.empty());
        assertThat(service.lines(days(TODAY, TODAY))).isEmpty();
        verify(staff, never()).staff(any(), any());
    }

    @Test
    void adminSeesEveryoneOrOneBranch() {
        login(Roles.COMPANY_ADMIN);
        service.lines(days(TODAY, TODAY));
        verify(staff).staff(COMPANY, null);
        service.lines(new AttendanceService.Filter(TODAY, TODAY, MUMBAI, null, null));
        verify(staff).staff(COMPANY, MUMBAI);
    }

    @Test
    void thirtyOneDaysAtMost() {
        assertThat(service.lines(days(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31)))).isEmpty();
        assertThatThrownBy(() -> service.lines(days(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 1))))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.lines(days(TODAY, TODAY.minusDays(1)))).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void disabledPersonShowsOnlyOnDaysTheyCame() {
        UUID gone = UUID.randomUUID();
        when(staff.staff(COMPANY, PUNE)).thenReturn(List.of(person(gone, "Gone", false, null)));
        in(gone, "2026-12-03T03:30:00Z", "2026-12-03T12:30:00Z", "USER");
        assertThat(service.lines(days(LocalDate.of(2026, 12, 1), TODAY))).singleElement()
                .satisfies(l -> assertThat(l.day().date()).isEqualTo(LocalDate.of(2026, 12, 3)));
    }

    @Test
    void nobodyIsAbsentBeforeCountingStarted() {
        AttendanceSettings s = new AttendanceSettings();
        s.setCountFrom(LocalDate.of(2026, 12, 7));
        when(settings.findByCompanyId(COMPANY)).thenReturn(Optional.of(s));
        when(staff.staff(COMPANY, PUNE)).thenReturn(List.of(person(UUID.randomUUID(), "A", true, null)));
        assertThat(service.lines(days(LocalDate.of(2026, 12, 1), TODAY.plusDays(3)))).extracting(l -> l.day().date())
                .containsExactly(LocalDate.of(2026, 12, 7), TODAY);
    }

    @Test
    void todayListsThoseNotInFirstThenLate() {
        UUID onTime = UUID.randomUUID();
        UUID late = UUID.randomUUID();
        when(staff.staff(COMPANY, PUNE)).thenReturn(List.of(person(onTime, "Anil", true, null), person(late, "Bela", true, null),
                person(UUID.randomUUID(), "Charu", true, null)));
        in(onTime, "2026-12-08T03:20:00Z", null, null);
        in(late, "2026-12-08T05:00:00Z", null, null);
        AttendanceReportResponse r = service.report(days(TODAY, TODAY), 0, 2);
        assertThat(r.rows().content()).extracting(AttendanceReportResponse.Row::name).containsExactly("Charu", "Bela");
        assertThat(r.rows().totalElements()).isEqualTo(3);
        assertThat(r.totals()).isEqualTo(new AttendanceReportResponse.Totals(2, 0, 1, 1, 0));
    }

    @Test
    void searchFindsNameOrEmployeeId() {
        when(staff.staff(COMPANY, PUNE)).thenReturn(List.of(person(UUID.randomUUID(), "Anil", true, null),
                person(UUID.randomUUID(), "Bela", true, null)));
        assertThat(service.lines(new AttendanceService.Filter(TODAY, TODAY, null, null, " e-be "))).hasSize(1);
        assertThat(service.lines(new AttendanceService.Filter(TODAY, TODAY, null, null, "anil"))).hasSize(1);
    }

    @Test
    void onlyTheCompanyAdminChangesShiftTimes() {
        AttendanceSettingsDto wanted = new AttendanceSettingsDto(LocalTime.of(10, 0), Set.of(DayOfWeek.SUNDAY, DayOfWeek.SATURDAY));
        assertThatThrownBy(() -> service.updateSettings(wanted)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.updateShiftStart(ME, null)).isInstanceOf(ForbiddenException.class);
        login(Roles.COMPANY_ADMIN);
        assertThat(service.updateSettings(wanted)).isEqualTo(wanted);
        assertThat(service.updateSettings(new AttendanceSettingsDto(LocalTime.of(10, 0), Set.of())).weeklyOff()).isEmpty();
        assertThatThrownBy(() -> service.updateShiftStart(ME, null)).isInstanceOf(ResourceNotFoundException.class);
    }
}
