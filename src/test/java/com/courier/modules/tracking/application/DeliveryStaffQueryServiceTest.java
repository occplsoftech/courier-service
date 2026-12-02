package com.courier.modules.tracking.application;

import com.courier.modules.tracking.api.dto.LiveStaffResponse;
import com.courier.modules.tracking.api.dto.RouteResponse;
import com.courier.modules.tracking.domain.DeliveryActivityPort;
import com.courier.modules.tracking.domain.DutySession;
import com.courier.modules.tracking.domain.DutyUserPort;
import com.courier.modules.tracking.domain.LocationPoint;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ApiException;
import com.courier.shared.exception.ErrorCode;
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
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeliveryStaffQueryServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID MANAGER = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID OTHER_BRANCH = UUID.randomUUID();
    private static final UUID RIDER = UUID.randomUUID();
    private static final UUID RIDER2 = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-02T10:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 2);

    private final DutyService duty = mock(DutyService.class);
    private final LocationService locations = mock(LocationService.class);
    private final DutyUserPort users = mock(DutyUserPort.class);
    private final DeliveryActivityPort activity = mock(DeliveryActivityPort.class);
    private DeliveryStaffQueryService service;

    @BeforeEach
    void setUp() {
        service = new DeliveryStaffQueryService(duty, locations, users, activity, Clock.fixed(NOW, ZoneOffset.UTC));
        when(users.branchOfUser(MANAGER, COMPANY)).thenReturn(Optional.of(BRANCH));
        when(duty.openSession(any(), any())).thenReturn(Optional.empty());
        when(locations.latestPoint(any(), any())).thenReturn(Optional.empty());
        when(activity.countsOn(any(), any(), any())).thenReturn(Map.of());
        login(MANAGER, Roles.BRANCH_MANAGER);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        CompanyContext.clear();
    }

    private static void login(UUID id, String role) {
        AuthenticatedUser p = new AuthenticatedUser(id, COMPANY, "m@x.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    private static DutyUserPort.StaffUser staff(UUID id, String name, UUID branch) {
        return new DutyUserPort.StaffUser(id, name, "9000000000", branch);
    }

    private static DutySession session(Instant start) {
        DutySession s = new DutySession();
        s.setCompanyId(COMPANY);
        s.setBranchId(BRANCH);
        s.setStartedAt(start);
        return s;
    }

    private static LocationPoint point(Instant at, String lat, String lng) {
        LocationPoint p = new LocationPoint();
        p.setRecordedAt(at);
        p.setLat(new BigDecimal(lat));
        p.setLng(new BigDecimal(lng));
        p.setAccuracyM(12);
        return p;
    }

    @Test
    void liveListsDeliveryPeopleOfBranch() {
        when(users.activeDeliveryPeople(COMPANY, BRANCH))
                .thenReturn(List.of(staff(RIDER, "Ravi", BRANCH), staff(RIDER2, "Asha", BRANCH)));

        List<LiveStaffResponse> live = service.live(null);

        assertThat(live).extracting(LiveStaffResponse::userId).containsExactly(RIDER, RIDER2);
        assertThat(live).allSatisfy(l -> {
            assertThat(l.onDuty()).isFalse();
            assertThat(l.lastPoint()).isNull();
            assertThat(l.lastSeenAt()).isNull();
        });
    }

    @Test
    void liveShowsLastPointAndCounts() {
        Instant start = Instant.parse("2026-12-02T04:00:00Z");
        Instant seen = Instant.parse("2026-12-02T09:58:00Z");
        when(users.activeDeliveryPeople(COMPANY, BRANCH)).thenReturn(List.of(staff(RIDER, "Ravi", BRANCH)));
        when(duty.openSession(COMPANY, RIDER)).thenReturn(Optional.of(session(start)));
        when(locations.latestPoint(COMPANY, RIDER)).thenReturn(Optional.of(point(seen, "12.971599", "77.594566")));
        when(activity.countsOn(eq(COMPANY), any(), eq(TODAY)))
                .thenReturn(Map.of(RIDER, new DeliveryActivityPort.DayCounts("DRS000042", 3, 5)));

        LiveStaffResponse r = service.live(null).get(0);

        assertThat(r.onDuty()).isTrue();
        assertThat(r.dutyStartedAt()).isEqualTo(start);
        assertThat(r.lastPoint().at()).isEqualTo(seen);
        assertThat(r.lastPoint().latitude()).isEqualByComparingTo("12.971599");
        assertThat(r.lastPoint().accuracyM()).isEqualTo(12);
        assertThat(r.lastSeenAt()).isEqualTo(seen);
        assertThat(r.currentDrsNumber()).isEqualTo("DRS000042");
        assertThat(r.deliveredToday()).isEqualTo(3);
        assertThat(r.pendingToday()).isEqualTo(5);
    }

    @Test
    void livePointFromBeforeThisDutyIsNotShown() {
        when(users.activeDeliveryPeople(COMPANY, BRANCH)).thenReturn(List.of(staff(RIDER, "Ravi", BRANCH)));
        when(duty.openSession(COMPANY, RIDER)).thenReturn(Optional.of(session(Instant.parse("2026-12-02T09:00:00Z"))));
        when(locations.latestPoint(COMPANY, RIDER))
                .thenReturn(Optional.of(point(Instant.parse("2026-12-01T12:00:00Z"), "12.9", "77.5")));

        assertThat(service.live(null).get(0).lastPoint()).isNull();
    }

    @Test
    void branchManagerOtherBranch404() {
        assertThatThrownBy(() -> service.live(OTHER_BRANCH)).isInstanceOf(ResourceNotFoundException.class);

        when(users.findDeliveryPerson(RIDER, COMPANY)).thenReturn(Optional.of(staff(RIDER, "Ravi", OTHER_BRANCH)));
        assertThatThrownBy(() -> service.route(RIDER, null)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void companyAdminAnyBranch() {
        UUID admin = UUID.randomUUID();
        login(admin, Roles.COMPANY_ADMIN);
        when(users.activeDeliveryPeople(COMPANY, null))
                .thenReturn(List.of(staff(RIDER, "Ravi", BRANCH), staff(RIDER2, "Asha", OTHER_BRANCH)));
        when(users.activeDeliveryPeople(COMPANY, OTHER_BRANCH)).thenReturn(List.of(staff(RIDER2, "Asha", OTHER_BRANCH)));

        assertThat(service.live(null)).hasSize(2);
        assertThat(service.live(OTHER_BRANCH)).extracting(LiveStaffResponse::userId).containsExactly(RIDER2);
        when(users.findDeliveryPerson(RIDER2, COMPANY)).thenReturn(Optional.of(staff(RIDER2, "Asha", OTHER_BRANCH)));
        assertThat(service.route(RIDER2, null)).isNotNull();
    }

    @Test
    void routeReturnsPointsSessionsAndPods() {
        Instant start = Instant.parse("2026-12-02T04:00:00Z");
        Instant end = Instant.parse("2026-12-02T09:00:00Z");
        DutySession s = session(start);
        s.setEndedAt(end);
        s.setEndReason(DutySession.END_USER);
        when(users.findDeliveryPerson(RIDER, COMPANY)).thenReturn(Optional.of(staff(RIDER, "Ravi", BRANCH)));
        when(locations.pointsOn(COMPANY, RIDER, TODAY)).thenReturn(List.of(point(start.plusSeconds(60), "12.9", "77.5")));
        when(duty.sessionsOn(COMPANY, RIDER, TODAY)).thenReturn(List.of(s));
        when(activity.podPointsOn(COMPANY, RIDER, TODAY)).thenReturn(List.of(
                new DeliveryActivityPort.PodPoint("AWB1", start.plusSeconds(600), new BigDecimal("12.91"), new BigDecimal("77.51"))));

        RouteResponse r = service.route(RIDER, null);

        assertThat(r.points()).hasSize(1);
        assertThat(r.points().get(0).at()).isEqualTo(start.plusSeconds(60));
        assertThat(r.dutySessions()).hasSize(1);
        assertThat(r.dutySessions().get(0).endReason()).isEqualTo("USER");
        assertThat(r.dutySessions().get(0).endedAt()).isEqualTo(end);
        assertThat(r.podPoints()).hasSize(1);
        assertThat(r.podPoints().get(0).trackingNumber()).isEqualTo("AWB1");
    }

    @Test
    void routeOlderThan30Days400() {
        when(users.findDeliveryPerson(RIDER, COMPANY)).thenReturn(Optional.of(staff(RIDER, "Ravi", BRANCH)));

        assertThat(service.route(RIDER, TODAY.minusDays(30))).isNotNull();
        assertThatThrownBy(() -> service.route(RIDER, TODAY.minusDays(31)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> service.route(RIDER, TODAY.plusDays(1))).isInstanceOf(ApiException.class);
    }

    @Test
    void deliveryPersonForbidden() {
        login(RIDER, Roles.DELIVERY_PERSON);

        assertThatThrownBy(() -> service.live(null)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.route(RIDER, null)).isInstanceOf(ForbiddenException.class);
    }
}
