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
    public DutySession start() {
        AuthenticatedUser caller = requireDeliveryPerson();
        DutyUserPort.LockedUser user = lock(caller);
        Optional<DutySession> open = openSession(caller.companyId(), caller.userId());
        if (open.isPresent()) {
            return open.get();
        }
        UUID branchId = Optional.ofNullable(user.branchId())
                .orElseThrow(() -> new BusinessRuleException("You are not assigned to a branch, so you cannot go on duty."));
        DutySession session = new DutySession();
        session.setUserId(caller.userId());
        session.setBranchId(branchId);
        session.setStartedAt(clock.instant());
        return repository.save(session);
    }

    @Override
    @Transactional
    public Optional<DutySession> end() {
        AuthenticatedUser caller = requireDeliveryPerson();
        lock(caller);
        return openSession(caller.companyId(), caller.userId()).map(s -> {
            s.setEndedAt(clock.instant());
            s.setEndReason(DutySession.END_USER);
            return repository.save(s);
        });
    }

    @Override
    public Optional<DutySession> current() {
        AuthenticatedUser caller = requireDeliveryPerson();
        return openSession(caller.companyId(), caller.userId());
    }

    @Override
    public Optional<DutySession> openSession(UUID companyId, UUID userId) {
        return repository.findFirstByCompanyIdAndUserIdAndEndedAtIsNullOrderByStartedAtDesc(companyId, userId);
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

    private static AuthenticatedUser requireDeliveryPerson() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (!caller.hasRole(Roles.DELIVERY_PERSON)) {
            throw new ForbiddenException("Only delivery people go on duty.");
        }
        return caller;
    }
}
