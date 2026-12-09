package com.courier.modules.tracking.application;

import com.courier.modules.tracking.api.dto.LiveStaffResponse;
import com.courier.modules.tracking.api.dto.RouteResponse;
import com.courier.modules.tracking.domain.AttendanceStaffPort;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Branch managers' and admins' view of staff: delivery people, and everyone else who is In; where they are, and a day's route. */
@Service
public class DeliveryStaffQueryService {

    static final int MAX_DAYS_BACK = 30;
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final DutyService dutyService;
    private final LocationService locationService;
    private final DutyUserPort userPort;
    private final DeliveryActivityPort activityPort;
    private final AttendanceStaffPort staffPort;
    private final Clock clock;

    @Autowired
    public DeliveryStaffQueryService(DutyService dutyService, LocationService locationService,
                                     DutyUserPort userPort, DeliveryActivityPort activityPort,
                                     AttendanceStaffPort staffPort) {
        this(dutyService, locationService, userPort, activityPort, staffPort, Clock.systemUTC());
    }

    /** Test seam: an injectable clock. */
    DeliveryStaffQueryService(DutyService dutyService, LocationService locationService, DutyUserPort userPort,
                              DeliveryActivityPort activityPort, AttendanceStaffPort staffPort, Clock clock) {
        this.dutyService = dutyService;
        this.locationService = locationService;
        this.userPort = userPort;
        this.activityPort = activityPort;
        this.staffPort = staffPort;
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
        List<LiveStaffResponse> rows = new ArrayList<>();
        if (!staff.isEmpty()) {
            Map<UUID, DeliveryActivityPort.DayCounts> counts =
                    activityPort.countsOn(companyId, staff.stream().map(DutyUserPort.StaffUser::userId).toList(), today());
            staff.forEach(u -> rows.add(toLive(companyId, u, counts.get(u.userId()))));
        }
        rows.addAll(staffWhoAreIn(companyId, branch, staff));
        return rows;
    }

    /** Everyone else placed at {@code branch} (null = whole company) with an open session, by name. */
    private List<LiveStaffResponse> staffWhoAreIn(UUID companyId, UUID branch, List<DutyUserPort.StaffUser> delivery) {
        Set<UUID> in = dutyService.openSessions(companyId).stream().map(DutySession::getUserId).collect(Collectors.toSet());
        if (in.isEmpty()) {
            return List.of();
        }
        Set<UUID> skip = delivery.stream().map(DutyUserPort.StaffUser::userId).collect(Collectors.toSet());
        return staffPort.staff(companyId, branch).stream()
                .filter(p -> p.active() && in.contains(p.id()) && !skip.contains(p.id()))
                .sorted(Comparator.comparing(AttendanceStaffPort.Person::name, String.CASE_INSENSITIVE_ORDER))
                .map(p -> toLive(companyId, p))
                .toList();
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
                .or(() -> staffPort.person(companyId, userId)
                        .map(p -> new DutyUserPort.StaffUser(p.id(), p.name(), null, p.placeId())))
                .filter(u -> scope.unrestricted() || (scope.branchId() != null && scope.branchId().equals(u.branchId())))
                .orElseThrow(() -> new ResourceNotFoundException("Staff member", userId));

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
        LiveStaffResponse.LastPoint last = lastPoint(companyId, u.userId(), open);
        return new LiveStaffResponse(u.userId(), u.name(), u.mobile(), u.branchId(), open.isPresent(),
                open.map(DutySession::getStartedAt).orElse(null), last, last == null ? null : last.at(),
                counts == null ? null : counts.currentDrsNumber(),
                counts == null ? 0 : counts.delivered(), counts == null ? 0 : counts.pending(),
                LiveStaffResponse.DELIVERY, null, null, open.map(DutySession::getInSource).orElse(null),
                open.map(DutySession::getInLat).orElse(null), open.map(DutySession::getInLng).orElse(null));
    }

    private LiveStaffResponse toLive(UUID companyId, AttendanceStaffPort.Person p) {
        Optional<DutySession> open = dutyService.openSession(companyId, p.id());
        LiveStaffResponse.LastPoint last = lastPoint(companyId, p.id(), open);
        return new LiveStaffResponse(p.id(), p.name(), null, p.placeId(), open.isPresent(),
                open.map(DutySession::getStartedAt).orElse(null), last, last == null ? null : last.at(),
                null, 0, 0, LiveStaffResponse.STAFF, p.designation(), p.placeName(),
                open.map(DutySession::getInSource).orElse(null),
                open.map(DutySession::getInLat).orElse(null), open.map(DutySession::getInLng).orElse(null));
    }

    /** Only a point from this session: nothing from before it, and nothing at all when not In. */
    private LiveStaffResponse.LastPoint lastPoint(UUID companyId, UUID userId, Optional<DutySession> open) {
        if (open.isEmpty()) {
            return null;
        }
        return locationService.latestPoint(companyId, userId)
                .filter(pt -> !pt.getRecordedAt().isBefore(open.get().getStartedAt()))
                .map(DeliveryStaffQueryService::toLastPoint).orElse(null);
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
