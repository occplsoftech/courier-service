package com.courier.modules.shipment.application;

import com.courier.modules.shipment.application.ShipmentService.BulkMovementResult;
import com.courier.modules.shipment.application.ShipmentService.MovementOutcome;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.PortalPickupPort;
import com.courier.modules.shipment.domain.RiderDutyPort;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.UserLookupPort;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * "Make my DRS": a delivery boy checks scanned numbers and puts the shipments of his own branch on a new DRS in his
 * own name. Every rule is checked here (and again by the assign step) so an old app or a direct call cannot take
 * another branch's shipments or put them on someone else's DRS.
 */
@Service
@RequiredArgsConstructor
public class SelfDrsService {

    static final String DELIVERY_OPERATOR = "DELIVERY_OPERATOR";
    static final int MAX_SHIPMENTS = 100;
    private static final String NOT_FOUND = "No shipment with this number.";

    private final ShipmentRepository shipmentRepository;
    private final DeliveryAssignmentRepository assignmentRepository;
    private final UserLookupPort userLookup;
    private final RiderDutyPort riderDuty;
    private final ShipmentService shipmentService;
    private final PortalPickupPort portalPickups;

    /** One scanned or typed number. {@code mine} = already on the caller's DRS (counts as done after a lost answer). */
    public record SelfDrsCheck(boolean ok, boolean mine, UUID shipmentId, String trackingNumber, String shipmentNumber,
                               SelfDrsRules.Kind kind,
                               String receiverName, String area, BigDecimal codAmount, String reason) {
    }

    /** {@code drsNumber} is null when nothing could be taken. Rows follow the request order. */
    public record SelfDrsResult(String drsNumber, List<Row> rows) {
        public record Row(UUID shipmentId, String trackingNumber, String shipmentNumber, boolean ok, String reason) {
        }
    }

    private record Rider(UUID companyId, UUID userId, UUID branchId) {
    }

    /**
     * Not a pure read: a customer portal booking still waiting as a pickup request gets its shipment here (once), because
     * the delivery boy has the parcel in hand and only a shipment can go on a DRS. No transaction of its own, so a refused
     * issue leaves nothing behind.
     */
    public SelfDrsCheck check(String number) {
        Rider rider = requireRider();
        String wanted = number == null ? "" : number.trim().toUpperCase(Locale.ROOT);
        List<Shipment> found = wanted.isEmpty() ? List.of()
                : shipmentRepository.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(rider.companyId(), List.of(wanted));
        if (found.isEmpty() && !wanted.isEmpty()) {
            PortalPickupPort.Issued issued = portalPickups.issueAt(rider.companyId(), wanted, rider.branchId()).orElse(null);
            if (issued != null && issued.reason() != null) {
                return new SelfDrsCheck(false, false, null, wanted, null, null, null, null, null, issued.reason());
            }
            if (issued != null) {
                found = shipmentRepository.findByCompanyIdAndShipmentNumber(rider.companyId(), issued.shipmentNumber())
                        .map(List::of).orElse(List.of());
            }
        }
        if (found.isEmpty()) {
            return new SelfDrsCheck(false, false, null, wanted, null, null, null, null, null, NOT_FOUND);
        }
        // A number can be one shipment's tracking number and another's shipment number: the tracking number wins.
        Shipment s = found.stream().filter(x -> wanted.equalsIgnoreCase(x.getTrackingNumber())).findFirst()
                .orElse(found.get(0));
        SelfDrsRules.Verdict v = judge(s, rider);
        if (!v.ok() && !v.mine()) {
            // Not his to take: no customer details of another branch's or rider's shipment.
            return new SelfDrsCheck(false, false, null, s.getTrackingNumber(), s.getShipmentNumber(), null, null, null, null,
                    v.reason());
        }
        return new SelfDrsCheck(v.ok(), v.mine(), s.getId(), s.getTrackingNumber(), s.getShipmentNumber(),
                v.kind(), s.getReceiverName(), s.getDeliveryPincode(), s.getCodAmount(), v.reason());
    }

    @Transactional
    public SelfDrsResult start(List<UUID> shipmentIds, UUID vehicleId) {
        if (shipmentIds == null || shipmentIds.isEmpty() || shipmentIds.size() > MAX_SHIPMENTS) {
            throw new BusinessRuleException("Send 1 to %d shipments.".formatted(MAX_SHIPMENTS));
        }
        Rider rider = requireRider();
        List<UUID> ids = List.copyOf(new LinkedHashSet<>(shipmentIds));
        Map<UUID, Shipment> byId = new java.util.HashMap<>();
        Map<UUID, String> rejected = new java.util.HashMap<>();
        Map<UUID, String> alreadyMine = new java.util.HashMap<>();
        List<UUID> takeable = new ArrayList<>();
        for (UUID id : ids) {
            Shipment s = shipmentRepository.findByIdWithinCompany(id, rider.companyId()).orElse(null);
            if (s == null) {
                rejected.put(id, NOT_FOUND);
                continue;
            }
            byId.put(id, s);
            SelfDrsRules.Verdict v = judge(s, rider);
            if (v.ok()) {
                takeable.add(id);
            } else if (v.mine()) {
                // Already went out on his DRS (a retry after a lost answer): done, not a failure.
                alreadyMine.put(id, assignmentRepository.findByShipmentIdWithinCompany(id, rider.companyId())
                        .map(a -> a.getDrsNumber()).orElse(null));
            } else {
                rejected.put(id, v.reason());
            }
        }
        String drsNumber = null;
        Map<String, MovementOutcome> outcomes = Map.of();
        if (!takeable.isEmpty()) {
            BulkMovementResult result = shipmentService.startOwnDrs(takeable, rider.userId(), vehicleId);
            drsNumber = result.drsNumber();
            outcomes = result.results().stream()
                    .collect(Collectors.toMap(MovementOutcome::reference, Function.identity(), (a, b) -> a));
        }
        List<SelfDrsResult.Row> rows = new ArrayList<>();
        for (UUID id : ids) {
            Shipment s = byId.get(id);
            String tracking = s == null ? null : s.getTrackingNumber();
            String number = s == null ? null : s.getShipmentNumber();
            if (rejected.containsKey(id)) {
                rows.add(new SelfDrsResult.Row(id, tracking, number, false, rejected.get(id)));
                continue;
            }
            if (alreadyMine.containsKey(id)) {
                rows.add(new SelfDrsResult.Row(id, tracking, number, true, null));
                continue;
            }
            MovementOutcome o = outcomes.get(s.getShipmentNumber());
            boolean ok = o != null && o.success();
            rows.add(new SelfDrsResult.Row(id, tracking, number, ok, ok ? null : (o == null ? "Not taken." : o.message())));
        }
        boolean anyTaken = rows.stream().anyMatch(SelfDrsResult.Row::ok);
        if (drsNumber == null || outcomes.values().stream().noneMatch(MovementOutcome::success)) {
            drsNumber = alreadyMine.values().stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
        }
        return new SelfDrsResult(anyTaken ? drsNumber : null, rows);
    }

    private SelfDrsRules.Verdict judge(Shipment s, Rider rider) {
        return SelfDrsRules.judge(s, rider.branchId(), rider.userId(),
                assignmentRepository.findByShipmentIdWithinCompany(s.getId(), rider.companyId()));
    }

    private Rider requireRider() {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.companyId() == null
                || !(caller.hasRole(Roles.DELIVERY_PERSON) || caller.hasRole(DELIVERY_OPERATOR))) {
            throw new ForbiddenException("Only a delivery boy can make his own DRS.");
        }
        UUID branch = userLookup.placeOf(caller.userId(), caller.companyId())
                .orElseThrow(() -> new BusinessRuleException("You are not assigned to a branch."));
        if (!riderDuty.onDuty(caller.companyId(), caller.userId())) {
            throw new BusinessRuleException("Go on duty first.");
        }
        return new Rider(caller.companyId(), caller.userId(), branch);
    }
}
