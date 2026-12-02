package com.courier.modules.tracking.application;

import com.courier.modules.tracking.api.dto.LiveStaffResponse;
import com.courier.modules.tracking.api.dto.RouteResponse;
import com.courier.modules.tracking.domain.DeliveryActivityPort;
import com.courier.modules.tracking.domain.DutySession;
import com.courier.modules.tracking.domain.DutyUserPort;
import com.courier.modules.tracking.domain.LocationPoint;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Branch managers' and admins' view of delivery staff: who is on duty and where, and a day's route. */
@Service
public class DeliveryStaffQueryService {

    static final int MAX_DAYS_BACK = 30;
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final DutyService dutyService;
    private final LocationService locationService;
    private final DutyUserPort userPort;
    private final DeliveryActivityPort activityPort;
    private final Clock clock;

    @Autowired
    public DeliveryStaffQueryService(DutyService dutyService, LocationService locationService,
                                     DutyUserPort userPort, DeliveryActivityPort activityPort) {
        this(dutyService, locationService, userPort, activityPort, Clock.systemUTC());
    }

    /** Test seam: an injectable clock. */
    DeliveryStaffQueryService(DutyService dutyService, LocationService locationService, DutyUserPort userPort,
                              DeliveryActivityPort activityPort, Clock clock) {
        this.dutyService = dutyService;
        this.locationService = locationService;
        this.userPort = userPort;
        this.activityPort = activityPort;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<LiveStaffResponse> live(UUID branchId) {
        AuthenticatedUser caller = requireReader();
        UUID companyId = caller.companyId();
        Scope scope = scopeOf(caller, companyId);
        UUID branch = branchId;
        if (!scope.unrestricted()) {
            if (scope.branchId() == null) {
                return List.of();
            }
            if (branchId != null && !branchId.equals(scope.branchId())) {
                throw new ResourceNotFoundException("Branch", branchId);
            }
            branch = scope.branchId();
        }
        List<DutyUserPort.StaffUser> staff = userPort.activeDeliveryPeople(companyId, branch);
        if (staff.isEmpty()) {
            return List.of();
        }
        LocalDate today = today();
        Map<UUID, DeliveryActivityPort.DayCounts> counts =
                activityPort.countsOn(companyId, staff.stream().map(DutyUserPort.StaffUser::userId).toList(), today);
        return staff.stream().map(u -> toLive(companyId, u, counts.get(u.userId()))).toList();
    }

    @Transactional(readOnly = true)
    public RouteResponse route(UUID userId, LocalDate date) {
        AuthenticatedUser caller = requireReader();
        UUID companyId = caller.companyId();
        LocalDate today = today();
        LocalDate day = date != null ? date : today;
        if (day.isAfter(today) || day.isBefore(today.minusDays(MAX_DAYS_BACK))) {
            throw new BusinessRuleException(ErrorCode.VALIDATION_FAILED,
                    "date must be today or up to %d days back.".formatted(MAX_DAYS_BACK));
        }
        Scope scope = scopeOf(caller, companyId);
        DutyUserPort.StaffUser user = userPort.findDeliveryPerson(userId, companyId)
                .filter(u -> scope.unrestricted() || (scope.branchId() != null && scope.branchId().equals(u.branchId())))
                .orElseThrow(() -> new ResourceNotFoundException("Delivery person", userId));

        List<RouteResponse.RoutePoint> points = locationService.pointsOn(companyId, user.userId(), day).stream()
                .map(p -> new RouteResponse.RoutePoint(p.getRecordedAt(), p.getLat(), p.getLng())).toList();
        List<RouteResponse.DutySessionItem> sessions = dutyService.sessionsOn(companyId, user.userId(), day).stream()
                .map(s -> new RouteResponse.DutySessionItem(s.getStartedAt(), s.getEndedAt(), s.getEndReason())).toList();
        List<RouteResponse.PodPointItem> pods = activityPort.podPointsOn(companyId, user.userId(), day).stream()
                .map(p -> new RouteResponse.PodPointItem(p.trackingNumber(), p.capturedAt(), p.latitude(), p.longitude()))
                .toList();
        return new RouteResponse(points, sessions, pods);
    }

    private LiveStaffResponse toLive(UUID companyId, DutyUserPort.StaffUser u, DeliveryActivityPort.DayCounts counts) {
        Optional<DutySession> open = dutyService.openSession(companyId, u.userId());
        LiveStaffResponse.LastPoint last = null;
        if (open.isPresent()) {
            // Only a point from this duty: nothing from before it, and nothing at all off duty.
            last = locationService.latestPoint(companyId, u.userId())
                    .filter(p -> !p.getRecordedAt().isBefore(open.get().getStartedAt()))
                    .map(DeliveryStaffQueryService::toLastPoint).orElse(null);
        }
        return new LiveStaffResponse(u.userId(), u.name(), u.mobile(), u.branchId(), open.isPresent(),
                open.map(DutySession::getStartedAt).orElse(null), last, last == null ? null : last.at(),
                counts == null ? null : counts.currentDrsNumber(),
                counts == null ? 0 : counts.delivered(), counts == null ? 0 : counts.pending());
    }

    private static LiveStaffResponse.LastPoint toLastPoint(LocationPoint p) {
        return new LiveStaffResponse.LastPoint(p.getRecordedAt(), p.getLat(), p.getLng(), p.getAccuracyM());
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(INDIA));
    }

    private AuthenticatedUser requireReader() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.hasRole(Roles.DELIVERY_PERSON)) {
            throw new ForbiddenException("Delivery people cannot view staff locations.");
        }
        if (caller.companyId() == null) {
            throw new ForbiddenException("A company is required.");
        }
        return caller;
    }

    /** Company admins see every branch; anyone else only their own (null when they have none, which matches nothing). */
    private Scope scopeOf(AuthenticatedUser caller, UUID companyId) {
        if (caller.hasRole(Roles.COMPANY_ADMIN)) {
            return new Scope(true, null);
        }
        return new Scope(false, userPort.branchOfUser(caller.userId(), companyId).orElse(null));
    }

    private record Scope(boolean unrestricted, UUID branchId) { }
}
