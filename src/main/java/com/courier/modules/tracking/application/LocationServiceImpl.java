package com.courier.modules.tracking.application;

import com.courier.modules.tracking.domain.AttendanceStaffPort;
import com.courier.modules.tracking.domain.DutySession;
import com.courier.modules.tracking.domain.LocationPoint;
import com.courier.modules.tracking.domain.LocationPointRepository;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
public class LocationServiceImpl implements LocationService {

    static final Duration RETENTION = Duration.ofDays(30);
    static final Duration FUTURE_TOLERANCE = Duration.ofMinutes(2);
    static final int PURGE_BATCH = 10_000;
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final BigDecimal MAX_LAT = BigDecimal.valueOf(90);
    private static final BigDecimal MAX_LNG = BigDecimal.valueOf(180);
    private static final BigDecimal MAX_SPEED = new BigDecimal("9999.99");

    private final LocationPointRepository repository;
    private final DutyService dutyService;
    private final AttendanceStaffPort staffPort;
    private final Clock clock;

    @Autowired
    public LocationServiceImpl(LocationPointRepository repository, DutyService dutyService, AttendanceStaffPort staffPort) {
        this(repository, dutyService, staffPort, Clock.systemUTC());
    }

    /** Test seam: an injectable clock. */
    LocationServiceImpl(LocationPointRepository repository, DutyService dutyService, AttendanceStaffPort staffPort,
                        Clock clock) {
        this.repository = repository;
        this.dutyService = dutyService;
        this.staffPort = staffPort;
        this.clock = clock;
    }

    @Override
    @Transactional
    public IngestResult ingest(List<Sample> samples) {
        AuthenticatedUser caller = requireSharer();
        if (samples == null || samples.isEmpty() || samples.size() > MAX_BATCH) {
            throw new BusinessRuleException(ErrorCode.VALIDATION_FAILED,
                    "Send between 1 and " + MAX_BATCH + " points per request.");
        }
        DutySession session = dutyService.openSession(caller.companyId(), caller.userId())
                .orElseThrow(() -> new BusinessRuleException(ErrorCode.NOT_ON_DUTY, "Not on duty"));

        Instant now = clock.instant();
        Instant latest = now.plus(FUTURE_TOLERANCE);
        List<Sample> valid = new ArrayList<>(samples.size());
        for (Sample s : samples) {
            if (isAcceptable(s, session.getStartedAt(), latest)) {
                valid.add(s);
            }
        }
        // Retries: the app resends a batch after a timeout. Points already stored for this session (or repeated
        // inside this batch) are not stored again but still count as accepted so the client clears them.
        Set<Instant> seen = new HashSet<>();
        if (!valid.isEmpty()) {
            Instant min = valid.stream().map(s -> micros(s.at())).min(Instant::compareTo).orElseThrow();
            Instant max = valid.stream().map(s -> micros(s.at())).max(Instant::compareTo).orElseThrow();
            seen.addAll(repository.findRecordedAtBySession(session.getId(), min, max));
        }
        List<LocationPoint> keep = new ArrayList<>(valid.size());
        for (Sample s : valid) {
            if (!seen.add(micros(s.at()))) {
                continue;
            }
            LocationPoint p = new LocationPoint();
            p.setCompanyId(caller.companyId());
            p.setUserId(caller.userId());
            p.setDutySessionId(session.getId());
            p.setRecordedAt(micros(s.at()));
            p.setReceivedAt(now);
            p.setLat(s.latitude().setScale(6, RoundingMode.HALF_UP));
            p.setLng(s.longitude().setScale(6, RoundingMode.HALF_UP));
            p.setAccuracyM(s.accuracyM() != null && s.accuracyM() >= 0 ? s.accuracyM() : null);
            p.setSpeed(validSpeed(s.speed()));
            p.setBattery(s.battery() != null && s.battery() >= 0 && s.battery() <= 100 ? s.battery() : null);
            keep.add(p);
        }
        if (!keep.isEmpty()) {
            repository.saveAll(keep);
        }
        return new IngestResult(valid.size(), samples.size() - valid.size());
    }

    @Override
    public Optional<LocationPoint> latestPoint(UUID companyId, UUID userId) {
        return repository.findFirstByCompanyIdAndUserIdOrderByRecordedAtDesc(companyId, userId);
    }

    @Override
    public List<LocationPoint> pointsOn(UUID companyId, UUID userId, LocalDate dayIst) {
        Instant from = dayIst.atStartOfDay(INDIA).toInstant();
        Instant to = dayIst.plusDays(1).atStartOfDay(INDIA).toInstant();
        return repository.findBetween(companyId, userId, from, to);
    }

    /**
     * Cross-company on purpose: retention is purely time-based, so the delete runs as native SQL with no
     * company filter and no CompanyContext (same as the other scheduler-thread jobs).
     */
    @Override
    public long purgeExpired() {
        Instant cutoff = clock.instant().minus(RETENTION);
        long total = 0;
        int deleted;
        do {
            deleted = repository.deleteExpiredBatch(cutoff, PURGE_BATCH);
            total += deleted;
        } while (deleted == PURGE_BATCH);
        if (total > 0) {
            log.info("Location purge: {} point(s) older than {} deleted", total, RETENTION);
        }
        return total;
    }

    /** Column is DATETIME(6): compare and store at microsecond precision. */
    private static Instant micros(Instant at) {
        return at.truncatedTo(ChronoUnit.MICROS);
    }

    private static boolean isAcceptable(Sample s, Instant sessionStart, Instant latest) {
        if (s == null || s.at() == null || s.latitude() == null || s.longitude() == null) {
            return false;
        }
        if (s.latitude().abs().compareTo(MAX_LAT) > 0 || s.longitude().abs().compareTo(MAX_LNG) > 0) {
            return false;
        }
        return !s.at().isBefore(sessionStart) && !s.at().isAfter(latest);
    }

    private static BigDecimal validSpeed(BigDecimal speed) {
        if (speed == null || speed.signum() < 0 || speed.compareTo(MAX_SPEED) > 0) {
            return null;
        }
        return speed.setScale(2, RoundingMode.HALF_UP);
    }

    /** A delivery person on duty, or any company staff member who is In (customers, vendors and platform logins are not). */
    private AuthenticatedUser requireSharer() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        boolean staff = caller.companyId() != null && staffPort.person(caller.companyId(), caller.userId()).isPresent();
        if (!caller.hasRole(Roles.DELIVERY_PERSON) && !staff) {
            throw new ForbiddenException("Location is shared only by company staff.");
        }
        return caller;
    }
}
