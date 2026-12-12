package com.courier.modules.shipment.application;

import com.courier.modules.pod.domain.PodVerification;
import com.courier.modules.pod.domain.PodVerificationRepository;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.SecurityUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The delivery boy's own work at a glance (My Work tabs): what is still out with him, what he delivered in the last
 * 7 days, and which of those still need a POD photo (none yet, or rejected). Read only; only the caller's own
 * assignments are ever loaded.
 */
@Service
public class MyDeliveriesService {

    /** How far back Delivered and POD pending reach. */
    public static final Duration WINDOW = Duration.ofDays(7);

    public record Item(UUID shipmentId, String trackingNumber, String shipmentNumber, String drsNumber, String receiverName,
                       String receiverAddress, String receiverContact, BigDecimal codAmount, Instant assignedAt,
                       Instant deliveredAt, String podState, String podReason) {
    }

    public record Counts(int pending, int delivered, int podPending, int podRejected) {
    }

    public record MyDeliveries(List<Item> pending, List<Item> delivered, List<Item> podPending, Counts counts) {
    }

    private final DeliveryAssignmentRepository assignments;
    private final ShipmentRepository shipments;
    private final PodVerificationRepository pods;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public MyDeliveriesService(DeliveryAssignmentRepository assignments, ShipmentRepository shipments,
                               PodVerificationRepository pods) {
        this(assignments, shipments, pods, Clock.systemUTC());
    }

    /** Test seam: a fixed clock. */
    MyDeliveriesService(DeliveryAssignmentRepository assignments, ShipmentRepository shipments,
                        PodVerificationRepository pods, Clock clock) {
        this.assignments = assignments;
        this.shipments = shipments;
        this.pods = pods;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('DELIVERY_PERSON','DELIVERY_OPERATOR')")
    public MyDeliveries mine() {
        AuthenticatedUser me = SecurityUtils.requireCurrentUser();
        UUID companyId = me.companyId();
        Set<UUID> mine = Set.of(me.userId());
        Instant now = clock.instant();

        List<DeliveryAssignment> open = assignments.findOpenForUsers(companyId, mine);
        List<DeliveryAssignment> done = assignments.findDeliveredForUsersBetween(companyId, mine, now.minus(WINDOW), now);

        List<UUID> ids = new ArrayList<>();
        open.forEach(a -> ids.add(a.getShipmentId()));
        done.forEach(a -> ids.add(a.getShipmentId()));
        Map<UUID, Shipment> byId = ids.isEmpty() ? Map.of()
                : shipments.findAllByCompanyIdAndIdIn(companyId, ids).stream()
                        .collect(Collectors.toMap(Shipment::getId, Function.identity(), (a, b) -> a));
        Map<UUID, PodVerification> latestPod = new HashMap<>();
        if (!done.isEmpty()) {
            // Newest first from the repository: the first row kept per shipment is its latest.
            pods.findAllByShipmentIdInWithinCompany(done.stream().map(DeliveryAssignment::getShipmentId).toList(), companyId)
                    .forEach(v -> latestPod.putIfAbsent(v.getShipmentId(), v));
        }

        List<Item> pending = open.stream()
                .sorted(Comparator.comparing(DeliveryAssignment::getAssignedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .map(a -> item(a, byId.get(a.getShipmentId()), null, null))
                .filter(java.util.Objects::nonNull)
                .toList();
        List<Item> delivered = done.stream()
                .sorted(Comparator.comparing(DeliveryAssignment::getDeliveredAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .map(a -> {
                    PodVerification v = latestPod.get(a.getShipmentId());
                    return item(a, byId.get(a.getShipmentId()), podState(a, v), podReason(v));
                })
                .filter(java.util.Objects::nonNull)
                .toList();
        List<Item> podPending = new ArrayList<>();
        delivered.stream().filter(i -> "REJECTED".equals(i.podState())).forEach(podPending::add);
        delivered.stream().filter(i -> "NONE".equals(i.podState())).forEach(podPending::add);

        int rejected = (int) podPending.stream().filter(i -> "REJECTED".equals(i.podState())).count();
        return new MyDeliveries(pending, delivered, List.copyOf(podPending),
                new Counts(pending.size(), delivered.size(), podPending.size(), rejected));
    }

    private static Item item(DeliveryAssignment a, Shipment s, String podState, String podReason) {
        if (s == null) return null;
        return new Item(s.getId(), s.getTrackingNumber(), s.getShipmentNumber(), a.getDrsNumber(), s.getReceiverName(),
                s.getReceiverAddress(), s.getReceiverContact(), s.getCodAmount(), a.getAssignedAt(),
                a.getDeliveredAt(), podState, podReason);
    }

    private static String podState(DeliveryAssignment a, PodVerification v) {
        if (v == null) return a.getPodOverrideReason() != null ? "NOT_NEEDED" : "NONE";
        return switch (v.getVerificationStatus()) {
            case PENDING -> "CHECKING";
            case PASS -> "APPROVED";
            case FAIL -> "REJECTED";
        };
    }

    private static String podReason(PodVerification v) {
        if (v == null) return null;
        if (v.getRemark() != null && !v.getRemark().isBlank()) return v.getRemark();
        return v.getVerificationReasons();
    }
}
