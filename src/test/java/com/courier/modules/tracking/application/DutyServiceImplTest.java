package com.courier.modules.tracking.application;

import com.courier.modules.tracking.domain.DutySession;
import com.courier.modules.tracking.domain.DutySessionRepository;
import com.courier.modules.tracking.domain.DutyUserPort;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DutyServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID ME = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-02T10:00:00Z");

    private final DutySessionRepository repo = mock(DutySessionRepository.class);
    private final DutyUserPort users = mock(DutyUserPort.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private DutyServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new DutyServiceImpl(repo, users, clock);
        when(users.lockUser(ME, COMPANY)).thenReturn(Optional.of(new DutyUserPort.LockedUser(ME, BRANCH, false)));
        when(repo.save(any(DutySession.class))).thenAnswer(i -> i.getArgument(0));
        login(Roles.DELIVERY_PERSON);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        CompanyContext.clear();
    }

    private static void login(String role) {
        AuthenticatedUser p = new AuthenticatedUser(ME, COMPANY, "d@x.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    private DutySession session(Instant startedAt) {
        DutySession s = new DutySession();
        s.setCompanyId(COMPANY);
        s.setUserId(ME);
        s.setBranchId(BRANCH);
        s.setStartedAt(startedAt);
        return s;
    }

    private void open(DutySession s) {
        when(repo.findFirstByCompanyIdAndUserIdAndEndedAtIsNullOrderByStartedAtDesc(COMPANY, ME))
                .thenReturn(Optional.ofNullable(s));
    }

    @Test
    void startCreatesSession() {
        open(null);
        DutySession s = service.start();
        assertThat(s.getStartedAt()).isEqualTo(NOW);
        assertThat(s.getUserId()).isEqualTo(ME);
        assertThat(s.getBranchId()).isEqualTo(BRANCH);
        assertThat(s.getEndedAt()).isNull();
        verify(repo).save(s);
    }

    @Test
    void startWhileOpenReturnsSame() {
        DutySession existing = session(NOW.minusSeconds(600));
        open(existing);
        assertThat(service.start()).isSameAs(existing);
        verify(repo, never()).save(any());
    }

    @Test
    void endClosesWithUser() {
        DutySession existing = session(NOW.minusSeconds(600));
        open(existing);
        Optional<DutySession> ended = service.end();
        assertThat(ended).containsSame(existing);
        assertThat(existing.getEndedAt()).isEqualTo(NOW);
        assertThat(existing.getEndReason()).isEqualTo("USER");
    }

    @Test
    void endWithoutOpenIsNull() {
        open(null);
        assertThat(service.end()).isEmpty();
        verify(repo, never()).save(any());
    }

    @Test
    void getReturnsNullOffDuty() {
        open(null);
        assertThat(service.current()).isEmpty();
        DutySession existing = session(NOW.minusSeconds(60));
        open(existing);
        assertThat(service.current()).containsSame(existing);
    }

    private void placedAt(UUID place, boolean vendor) {
        when(users.lockUser(ME, COMPANY)).thenReturn(Optional.of(new DutyUserPort.LockedUser(ME, place, vendor)));
    }

    private static DutyMark at(Instant when, UUID sessionId) {
        return new DutyMark(sessionId, when, null, null, null, null, null);
    }

    @Test
    void officeStaffMarkInEvenWithoutABranch() {
        login(Roles.BRANCH_MANAGER);
        placedAt(null, false);
        open(null);
        DutySession s = service.start(DutyMark.NONE);
        assertThat(s.getStartedAt()).isEqualTo(NOW);
        assertThat(s.getBranchId()).isNull();
    }

    @Test
    void deliveryPersonStillNeedsABranch() {
        placedAt(null, false);
        open(null);
        assertThatThrownBy(service::start).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void vendorOfficeLoginRefusedButItsDeliveryPersonGoesOnDuty() {
        placedAt(BRANCH, true);
        open(null);
        assertThat(service.start().getBranchId()).isEqualTo(BRANCH);
        login(Roles.BRANCH_MANAGER);
        assertThatThrownBy(service::start).isInstanceOf(ForbiddenException.class);
    }

    /** An admin who opened the session of a branch manager must not mark that manager present. */
    @Test
    void someoneActingAsThePersonCannotMarkForThem() {
        AuthenticatedUser p = new AuthenticatedUser(ME, COMPANY, "d@x.test", Set.of(Roles.BRANCH_MANAGER), Set.of(), "jti", true);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
        placedAt(BRANCH, false);
        open(null);
        assertThatThrownBy(service::start).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(service::end).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void customersAndPlatformStaffRefused() {
        for (String role : List.of(Roles.CUSTOMER, Roles.SUPER_ADMIN, Roles.PLATFORM_ADMIN)) {
            login(role);
            assertThatThrownBy(service::start).isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(service::end).isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(service::current).isInstanceOf(ForbiddenException.class);
        }
        verify(repo, never()).save(any());
    }

    @Test
    void placeOfInAndOutIsStored() {
        open(null);
        DutySession s = service.start(new DutyMark(null, null, new BigDecimal("18.5204303"), new BigDecimal("73.8567437"),
                12, " Shaniwar Peth, Pune ", "WEB"));
        assertThat(s.getInLat()).isEqualByComparingTo("18.520430");
        assertThat(s.getInLng()).isEqualByComparingTo("73.856744");
        assertThat(s.getInAccuracyM()).isEqualTo(12);
        assertThat(s.getInAddress()).isEqualTo("Shaniwar Peth, Pune");
        assertThat(s.getInSource()).isEqualTo("WEB");

        open(s);
        service.end(new DutyMark(null, null, new BigDecimal("18.6"), new BigDecimal("73.9"), null, null, "APP"));
        assertThat(s.getOutLat()).isEqualByComparingTo("18.6");
        assertThat(s.getOutAddress()).isNull();
        assertThat(s.getOutSource()).isEqualTo("APP");
        assertThat(s.getInLat()).isEqualByComparingTo("18.520430");
    }

    @Test
    void impossiblePositionIsDroppedAndInStillWorks() {
        open(null);
        DutySession s = service.start(new DutyMark(null, null, new BigDecimal("91"), new BigDecimal("73"), 5, "x", "APP"));
        assertThat(s.getStartedAt()).isEqualTo(NOW);
        assertThat(s.getInLat()).isNull();
        assertThat(s.getInLng()).isNull();
        assertThat(s.getInAddress()).isNull();
    }

    @Test
    void lateOutKeepsTheTimeItWasPressed() {
        DutySession s = session(NOW.minusSeconds(7200));
        open(s);
        service.end(at(NOW.minusSeconds(3600), null));
        assertThat(s.getEndedAt()).isEqualTo(NOW.minusSeconds(3600));
    }

    @Test
    void outBeforeInOrInTheFutureCountsAsNow() {
        for (Instant wrong : List.of(NOW.minusSeconds(9000), NOW.plusSeconds(600))) {
            DutySession s = session(NOW.minusSeconds(7200));
            open(s);
            service.end(at(wrong, null));
            assertThat(s.getEndedAt()).isEqualTo(NOW);
        }
    }

    @Test
    void lateOutOfAnOlderSessionLeavesTheNewOneOpen() {
        DutySession fresh = session(NOW.minusSeconds(600));
        org.springframework.test.util.ReflectionTestUtils.setField(fresh, "id", UUID.randomUUID());
        open(fresh);
        UUID old = UUID.randomUUID();
        when(repo.findByIdAndCompanyIdAndUserId(old, COMPANY, ME)).thenReturn(Optional.empty());
        assertThat(service.end(at(NOW.minusSeconds(3600), old))).isEmpty();
        assertThat(fresh.isOpen()).isTrue();
    }

    @Test
    void lateOutCorrectsItsSessionClosedAfter16Hours() {
        DutySession auto = session(NOW.minus(Duration.ofHours(20)));
        auto.setEndedAt(NOW.minus(Duration.ofHours(4)));
        auto.setEndReason(DutySession.END_AUTO);
        UUID id = UUID.randomUUID();
        open(null);
        when(repo.findByIdAndCompanyIdAndUserId(id, COMPANY, ME)).thenReturn(Optional.of(auto));
        Instant pressed = NOW.minus(Duration.ofHours(11));
        assertThat(service.end(at(pressed, id))).containsSame(auto);
        assertThat(auto.getEndedAt()).isEqualTo(pressed);
        assertThat(auto.getEndReason()).isEqualTo(DutySession.END_USER);

        // Sent twice: nothing changes the second time.
        service.end(at(NOW.minus(Duration.ofHours(10)), id));
        assertThat(auto.getEndedAt()).isEqualTo(pressed);
    }

    @Test
    void autoCloseAfter16h() {
        DutySession old = session(NOW.minus(Duration.ofHours(20)));
        when(repo.findAllOpenStartedBefore(NOW.minus(Duration.ofHours(16)))).thenReturn(List.of(old));
        assertThat(service.autoCloseExpired()).isEqualTo(1);
        assertThat(old.getEndedAt()).isEqualTo(old.getStartedAt().plus(Duration.ofHours(16)));
        assertThat(old.getEndReason()).isEqualTo("AUTO");
        verify(repo).save(old);
    }

    @Test
    void autoCloseLeavesYoungSessions() {
        // The cutoff handed to the repository is exactly now - 16h, so younger sessions are never returned.
        when(repo.findAllOpenStartedBefore(NOW.minus(Duration.ofHours(16)))).thenReturn(List.of());
        assertThat(service.autoCloseExpired()).isZero();
        verify(repo, never()).save(any());
    }

    @Test
    void sessionsOnUsesIstDayBounds() {
        service.sessionsOn(COMPANY, ME, LocalDate.of(2026, 12, 2));
        verify(repo).findOverlapping(COMPANY, ME,
                Instant.parse("2026-12-01T18:30:00Z"), Instant.parse("2026-12-02T18:30:00Z"));
    }

    @Test
    void startLocksUserBeforeOpenSessionQuery() {
        open(null);
        service.start();
        var order = org.mockito.Mockito.inOrder(users, repo);
        order.verify(users).lockUser(ME, COMPANY);
        order.verify(repo).findFirstByCompanyIdAndUserIdAndEndedAtIsNullOrderByStartedAtDesc(COMPANY, ME);
    }

    @Test
    void endLocksUserBeforeOpenSessionQuery() {
        open(null);
        service.end();
        var order = org.mockito.Mockito.inOrder(users, repo);
        order.verify(users).lockUser(ME, COMPANY);
        order.verify(repo).findFirstByCompanyIdAndUserIdAndEndedAtIsNullOrderByStartedAtDesc(COMPANY, ME);
    }

    @Test
    void autoCloseSurvivesConcurrentChangeOnOneSession() {
        DutySession a = session(NOW.minus(Duration.ofHours(20)));
        DutySession b = session(NOW.minus(Duration.ofHours(18)));
        when(repo.findAllOpenStartedBefore(NOW.minus(Duration.ofHours(16)))).thenReturn(List.of(a, b));
        when(repo.save(a)).thenThrow(new org.springframework.dao.OptimisticLockingFailureException("x"));
        assertThat(service.autoCloseExpired()).isEqualTo(1);
        verify(repo).save(b);
    }
}
