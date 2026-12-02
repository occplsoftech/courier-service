package com.courier.modules.shipment.infrastructure;

import com.courier.modules.pod.domain.PodVerification;
import com.courier.modules.pod.domain.PodVerificationRepository;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.tracking.domain.DeliveryActivityPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Answers the live map's {@link DeliveryActivityPort} from {@code delivery_assignment} (the source {@code /me/drs}
 * groups) and the POD capture fields of {@code pod_verification}. Direct repository reads, no {@code @PreAuthorize}:
 * the tracking query service has already decided which staff the caller may see.
 */
@Component
@RequiredArgsConstructor
public class TrackingDeliveryDirectory implements DeliveryActivityPort {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final DeliveryAssignmentRepository assignmentRepository;
    private final PodVerificationRepository podRepository;
    private final ShipmentRepository shipmentRepository;

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, DayCounts> countsOn(UUID companyId, Collection<UUID> userIds, LocalDate dayIst) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        Instant from = start(dayIst);
        Instant to = start(dayIst.plusDays(1));
        Map<UUID, List<DeliveryAssignment>> open = assignmentRepository.findOpenForUsers(companyId, userIds).stream()
                .collect(Collectors.groupingBy(DeliveryAssignment::getDeliveryUserId));
        Map<UUID, Long> delivered = assignmentRepository.findDeliveredForUsersBetween(companyId, userIds, from, to).stream()
                .collect(Collectors.groupingBy(DeliveryAssignment::getDeliveryUserId, Collectors.counting()));
        Map<UUID, List<DeliveryAssignment>> assignedToday = assignmentRepository
                .findForUsersAssignedBetween(companyId, userIds, from, to).stream()
                .collect(Collectors.groupingBy(DeliveryAssignment::getDeliveryUserId));
        Map<UUID, DayCounts> counts = new HashMap<>();
        for (UUID userId : userIds) {
            List<DeliveryAssignment> openRows = open.getOrDefault(userId, List.of());
            long done = delivered.getOrDefault(userId, 0L);
            // Newest run that still has an open parcel; else the newest run assigned today; else none.
            String current = newestDrs(openRows);
            if (current == null) {
                current = newestDrs(assignedToday.getOrDefault(userId, List.of()));
            }
            if (!openRows.isEmpty() || done > 0 || current != null) {
                counts.put(userId, new DayCounts(current, (int) done, openRows.size()));
            }
        }
        return counts;
    }

    @Override
    @Transactional(readOnly = true)
    public List<PodPoint> podPointsOn(UUID companyId, UUID userId, LocalDate dayIst) {
        Instant from = start(dayIst);
        Instant to = start(dayIst.plusDays(1));
        Set<UUID> shipmentIds = assignmentRepository.findForUserTouchingBetween(companyId, userId, from, to).stream()
                .map(DeliveryAssignment::getShipmentId).collect(Collectors.toSet());
        if (shipmentIds.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> trackingNumbers = shipmentRepository.findAllById(shipmentIds).stream()
                .collect(Collectors.toMap(Shipment::getId, Shipment::getTrackingNumber, (a, b) -> a));
        return podRepository.findAllByShipmentIdInWithinCompany(shipmentIds, companyId).stream()
                .filter(v -> v.getCapturedAt() != null && Boolean.TRUE.equals(v.getLocationAvailable())
                        && v.getLatitude() != null && v.getLongitude() != null
                        && !v.getCapturedAt().isBefore(from) && v.getCapturedAt().isBefore(to))
                .sorted(Comparator.comparing(PodVerification::getCapturedAt))
                .map(v -> new PodPoint(trackingNumbers.get(v.getShipmentId()), v.getCapturedAt(),
                        v.getLatitude(), v.getLongitude()))
                .toList();
    }

    private static String newestDrs(List<DeliveryAssignment> rows) {
        return rows.stream().filter(d -> d.getDrsNumber() != null)
                .max(Comparator.comparing(DeliveryAssignment::getAssignedAt))
                .map(DeliveryAssignment::getDrsNumber).orElse(null);
    }

    private static Instant start(LocalDate day) {
        return day.atStartOfDay(INDIA).toInstant();
    }
}
