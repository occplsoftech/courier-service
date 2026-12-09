package com.courier.modules.tracking.application;

import com.courier.modules.tracking.application.LocationService.Sample;
import com.courier.modules.tracking.domain.AttendanceStaffPort;
import com.courier.modules.tracking.domain.DutySession;
import com.courier.modules.tracking.domain.LocationPoint;
import com.courier.modules.tracking.domain.LocationPointRepository;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LocationServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID ME = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-02T10:00:00Z");
    private static final Instant STARTED = NOW.minus(Duration.ofHours(2));

    private final LocationPointRepository repo = mock(LocationPointRepository.class);
    private final DutyService duty = mock(DutyService.class);
    private final AttendanceStaffPort staff = mock(AttendanceStaffPort.class);
    private LocationServiceImpl service;
    private DutySession session;

    @BeforeEach
    void setUp() {
        service = new LocationServiceImpl(repo, duty, staff, Clock.fixed(NOW, ZoneOffset.UTC));
        session = new DutySession();
        session.setCompanyId(COMPANY);
        session.setUserId(ME);
        session.setStartedAt(STARTED);
        when(duty.openSession(COMPANY, ME)).thenReturn(Optional.of(session));
        login(Roles.DELIVERY_PERSON);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void login(String role) {
        AuthenticatedUser p = new AuthenticatedUser(ME, COMPANY, "d@x.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    private static Sample sample(Instant at, String lat, String lng) {
        return new Sample(at, new BigDecimal(lat), new BigDecimal(lng), 12, new BigDecimal("3.5"), 80);
    }

    @SuppressWarnings("unchecked")
    private List<LocationPoint> saved() {
        ArgumentCaptor<List<LocationPoint>> c = ArgumentCaptor.forClass(List.class);
        verify(repo).saveAll(c.capture());
        return c.getValue();
    }

    @Test
    void acceptsBatchDuringDuty() {
        var result = service.ingest(List.of(
                sample(NOW.minusSeconds(120), "12.971599", "77.594566"),
                sample(NOW.minusSeconds(60), "12.972000", "77.595000")));

        assertThat(result.accepted()).isEqualTo(2);
        assertThat(result.dropped()).isZero();
        List<LocationPoint> pts = saved();
        assertThat(pts).hasSize(2).allSatisfy(p -> {
            assertThat(p.getDutySessionId()).isEqualTo(session.getId());
            assertThat(p.getCompanyId()).isEqualTo(COMPANY);
            assertThat(p.getUserId()).isEqualTo(ME);
            assertThat(p.getReceivedAt()).isEqualTo(NOW);
        });
    }

    @Test
    void retriedBatchNotStoredTwice() {
        Instant t1 = NOW.minusSeconds(120);
        Instant t2 = NOW.minusSeconds(60);
        when(repo.findRecordedAtBySession(eq(session.getId()), any(), any())).thenReturn(Set.of(t1, t2));

        var result = service.ingest(List.of(sample(t1, "12.9", "77.5"), sample(t2, "12.9", "77.5")));

        assertThat(result.accepted()).isEqualTo(2);
        assertThat(result.dropped()).isZero();
        verify(repo, never()).saveAll(any());
    }

    @Test
    void duplicateWithinBatchStoredOnce() {
        var result = service.ingest(List.of(
                sample(NOW.minusSeconds(60), "12.9", "77.5"),
                sample(NOW.minusSeconds(60), "12.9", "77.5"),
                sample(NOW.minusSeconds(30), "12.9", "77.5")));

        assertThat(result.accepted()).isEqualTo(3);
        assertThat(saved()).extracting(LocationPoint::getRecordedAt)
                .containsExactly(NOW.minusSeconds(60), NOW.minusSeconds(30));
    }

    @Test
    void notOnDuty409() {
        when(duty.openSession(COMPANY, ME)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.ingest(List.of(sample(NOW, "12.9", "77.5"))))
                .isInstanceOfSatisfying(BusinessRuleException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.NOT_ON_DUTY);
                    assertThat(e.getErrorCode().getStatus().value()).isEqualTo(409);
                    assertThat(e.getMessage()).isEqualTo("Not on duty");
                });
        verify(repo, never()).saveAll(any());
    }

    @Test
    void pointsOutsideSessionDropped() {
        var result = service.ingest(List.of(
                sample(STARTED.minusSeconds(1), "12.9", "77.5"),       // before session
                sample(NOW.plusSeconds(121), "12.9", "77.5"),           // too far in future
                sample(NOW.plusSeconds(119), "12.9", "77.5"),           // within tolerance
                sample(STARTED, "12.9", "77.5")));                      // exactly at start

        assertThat(result.accepted()).isEqualTo(2);
        assertThat(result.dropped()).isEqualTo(2);
        assertThat(saved()).extracting(LocationPoint::getRecordedAt)
                .containsExactly(NOW.plusSeconds(119), STARTED);
    }

    @Test
    void badCoordinatesDropped() {
        var result = service.ingest(List.of(
                sample(NOW, "90.000001", "77.5"),
                sample(NOW, "-91", "77.5"),
                sample(NOW, "12.9", "180.1"),
                sample(NOW, "12.9", "-181"),
                sample(NOW, "90", "180")));

        assertThat(result.accepted()).isEqualTo(1);
        assertThat(result.dropped()).isEqualTo(4);
    }

    @Test
    void over100Rejected() {
        List<Sample> many = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            many.add(sample(NOW, "12.9", "77.5"));
        }
        assertThatThrownBy(() -> service.ingest(many))
                .isInstanceOfSatisfying(BusinessRuleException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> service.ingest(List.of()))
                .isInstanceOf(BusinessRuleException.class);
        verify(repo, never()).saveAll(any());
    }

    @Test
    void staffWhoIsInSharesLocation() {
        login(Roles.OPERATOR);
        when(staff.person(COMPANY, ME)).thenReturn(Optional.of(new AttendanceStaffPort.Person(ME, "Asha", "E1", null, null,
                null, null, null, true, "ACTIVE", null, LocalDate.of(2026, 1, 1), null, null, Set.of())));
        var result = service.ingest(List.of(sample(NOW.minusSeconds(60), "12.9", "77.5")));
        assertThat(result.accepted()).isEqualTo(1);
        assertThat(saved()).hasSize(1);
    }

    @Test
    void vendorOrCustomerCannotShare() {
        login(Roles.CUSTOMER);
        when(staff.person(COMPANY, ME)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.ingest(List.of(sample(NOW, "12.9", "77.5"))))
                .isInstanceOf(ForbiddenException.class);
        verify(repo, never()).saveAll(any());
    }

    @Test
    void purgeDeletesOlderThan30Days() {
        Instant cutoff = NOW.minus(Duration.ofDays(30));
        when(repo.deleteExpiredBatch(eq(cutoff), eq(10_000))).thenReturn(10_000, 10_000, 250);

        long total = service.purgeExpired();

        assertThat(total).isEqualTo(20_250);
        verify(repo, times(3)).deleteExpiredBatch(cutoff, 10_000);
    }

    @Test
    void purgeKeepsRecent() {
        // Nothing older than the cutoff: one call, which removes nothing, and the loop stops.
        when(repo.deleteExpiredBatch(any(), anyInt())).thenReturn(0);

        assertThat(service.purgeExpired()).isZero();
        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
        verify(repo, times(1)).deleteExpiredBatch(cutoff.capture(), eq(10_000));
        // Anything recorded after the cutoff (e.g. 29 days ago) is not matched by "recorded_at < cutoff".
        assertThat(NOW.minus(Duration.ofDays(29))).isAfter(cutoff.getValue());
        assertThat(NOW.minus(Duration.ofDays(31))).isBefore(cutoff.getValue());
    }
}
