package com.courier.modules.tracking.application;

import com.courier.modules.tracking.domain.DutySession;
import com.courier.modules.tracking.domain.DutySessionRepository;
import com.courier.modules.tracking.domain.DutyUserPort;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
public class DutyServiceImpl implements DutyService {

    static final Duration MAX_SESSION = Duration.ofHours(16);
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private static final BigDecimal MAX_LAT = BigDecimal.valueOf(90);
    private static final BigDecimal MAX_LNG = BigDecimal.valueOf(180);

    private final DutySessionRepository repository;
    private final DutyUserPort userPort;
    private final Clock clock;

    @Autowired
    public DutyServiceImpl(DutySessionRepository repository, DutyUserPort userPort) {
        this(repository, userPort, Clock.systemUTC());
    }

    /** Test seam: an injectable clock. */
    DutyServiceImpl(DutySessionRepository repository, DutyUserPort userPort, Clock clock) {
        this.repository = repository;
        this.userPort = userPort;
        this.clock = clock;
    }

    @Override
    @Transactional
    public DutySession start(DutyMark mark) {
        AuthenticatedUser caller = requireInPerson();
        DutyUserPort.LockedUser user = lock(caller);
        Optional<DutySession> open = openSession(caller.companyId(), caller.userId());
        if (open.isPresent()) {
            return open.get();
        }
        if (caller.hasRole(Roles.DELIVERY_PERSON)) {
            if (user.branchId() == null) {
                throw new BusinessRuleException("You are not assigned to a branch, so you cannot go on duty.");
            }
        } else if (user.vendor()) {
            throw new ForbiddenException("Attendance is for company staff.");
        }
        DutySession session = new DutySession();
        session.setUserId(caller.userId());
        session.setBranchId(user.branchId());
        session.setStartedAt(clock.instant());
        session.setInSource(mark.source());
        if (validPosition(mark)) {
            session.setInLat(round(mark.lat()));
            session.setInLng(round(mark.lng()));
            session.setInAccuracyM(accuracy(mark));
            session.setInAddress(address(mark));
        }
        return repository.save(session);
    }

    @Override
    @Transactional
    public Optional<DutySession> end(DutyMark mark) {
        AuthenticatedUser caller = requireInPerson();
        lock(caller);
        Optional<DutySession> target = openSession(caller.companyId(), caller.userId());
        if (mark.sessionId() != null && target.filter(s -> mark.sessionId().equals(s.getId())).isEmpty()) {
            // Not the open one: an Out sent late. Only a session closed for want of an Out can still take it.
            target = repository.findByIdAndCompanyIdAndUserId(mark.sessionId(), caller.companyId(), caller.userId())
                    .filter(s -> DutySession.END_AUTO.equals(s.getEndReason()) && mark.at() != null
                            && mark.at().isAfter(s.getStartedAt()) && mark.at().isBefore(s.getEndedAt()));
        }
        return target.map(s -> {
            Instant now = clock.instant();
            boolean pressedEarlier = mark.at() != null && mark.at().isAfter(s.getStartedAt()) && mark.at().isBefore(now);
            s.setEndedAt(pressedEarlier ? mark.at() : now);
            s.setEndReason(DutySession.END_USER);
            s.setOutSource(mark.source());
            if (validPosition(mark)) {
                s.setOutLat(round(mark.lat()));
                s.setOutLng(round(mark.lng()));
                s.setOutAccuracyM(accuracy(mark));
                s.setOutAddress(address(mark));
            }
            return repository.save(s);
        });
    }

    @Override
    public Optional<DutySession> current() {
        AuthenticatedUser caller = requireStaff();
        return openSession(caller.companyId(), caller.userId());
    }

    @Override
    public Optional<DutySession> openSession(UUID companyId, UUID userId) {
        return repository.findFirstByCompanyIdAndUserIdAndEndedAtIsNullOrderByStartedAtDesc(companyId, userId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<DutySession> openSessions(UUID companyId) {
        return repository.findByCompanyIdAndEndedAtIsNull(companyId);
    }

    /** Sessions can span two IST days; callers clip points to the day. */
    @Override
    public List<DutySession> sessionsOn(UUID companyId, UUID userId, LocalDate dayIst) {
        Instant from = dayIst.atStartOfDay(INDIA).toInstant();
        Instant to = dayIst.plusDays(1).atStartOfDay(INDIA).toInstant();
        return repository.findOverlapping(companyId, userId, from, to);
    }

    @Override
    public int autoCloseExpired() {
        Instant cutoff = clock.instant().minus(MAX_SESSION);
        int closed = 0;
        for (DutySession s : repository.findAllOpenStartedBefore(cutoff)) {
            s.setEndedAt(s.getStartedAt().plus(MAX_SESSION));
            s.setEndReason(DutySession.END_AUTO);
            try {
                CompanyContext.runAs(s.getCompanyId(), () -> repository.save(s));
                closed++;
            } catch (OptimisticLockingFailureException e) {
                // The user ended duty at the same moment; the next run sees the session already closed.
                log.warn("Duty auto-close skipped session {}: changed concurrently", s.getId());
            }
        }
        if (closed > 0) {
            log.info("Duty auto-close: {} session(s) closed after {}", closed, MAX_SESSION);
        }
        return closed;
    }

    /**
     * Must be the VERY FIRST database statement of the transaction. On MySQL InnoDB (REPEATABLE READ) the first
     * plain read fixes the transaction's snapshot, so a read before the lock would keep seeing old data after
     * waiting for it and miss a session the other request just committed.
     */
    private DutyUserPort.LockedUser lock(AuthenticatedUser caller) {
        return userPort.lockUser(caller.userId(), caller.companyId())
                .orElseThrow(() -> new ForbiddenException("Unknown user."));
    }

    private static boolean validPosition(DutyMark m) {
        return m.lat() != null && m.lng() != null
                && m.lat().abs().compareTo(MAX_LAT) <= 0 && m.lng().abs().compareTo(MAX_LNG) <= 0;
    }

    /** The columns are DECIMAL(9,6). */
    private static BigDecimal round(BigDecimal degrees) {
        return degrees.setScale(6, RoundingMode.HALF_UP);
    }

    private static Integer accuracy(DutyMark m) {
        return m.accuracyM() != null && m.accuracyM() >= 0 ? m.accuracyM() : null;
    }

    private static String address(DutyMark m) {
        return m.address() == null || m.address().isBlank() ? null : m.address().trim();
    }

    /** Company users. Whether someone belongs to a vendor is known only from their branch, so start() checks that. */
    private static AuthenticatedUser requireInPerson() {
        AuthenticatedUser caller = requireStaff();
        if (caller.impersonated()) {
            throw new ForbiddenException("Only the person themselves can mark In or Out.");
        }
        return caller;
    }

    private static AuthenticatedUser requireStaff() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.companyId() == null || caller.hasRole(Roles.CUSTOMER)
                || caller.hasRole(Roles.SUPER_ADMIN) || caller.hasRole(Roles.PLATFORM_ADMIN)) {
            throw new ForbiddenException("Attendance is for company staff.");
        }
        return caller;
    }
}
