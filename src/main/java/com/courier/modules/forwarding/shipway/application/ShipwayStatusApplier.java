package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.forwarding.shipway.domain.ShipwayOutcome;
import com.courier.modules.forwarding.shipway.domain.ShipwayTracking;
import com.courier.modules.forwarding.shipway.domain.ShipwayTrackingRepository;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient.Track;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.application.ShipmentService.DeliverCommand;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.DeliveryProof;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.exception.BusinessRuleException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Turns one Shipway answer into our shipment's state. Always saves the partner's latest status. Then, only while the shipment
 * is still out for delivery with the same co-loader: Delivered ({@code DEL}) closes the delivery, RTO / RTO Delivered starts
 * the return to the sender, Cancelled / Lost flags it for staff. Anything staff already did wins: the row just stops.
 * Must run inside {@link ShipwayActor#run} (the shipment methods need the company and an actor).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShipwayStatusApplier {

    static final Duration RECHECK = Duration.ofHours(1);
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final Set<String> RETURNED = Set.of("RTO", "RTD");
    private static final Set<String> FLAG = Set.of("CAN", "LOST");
    private static final List<DateTimeFormatter> TIME_FORMATS = List.of(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm"),
            DateTimeFormatter.ISO_LOCAL_DATE_TIME);

    private final ShipmentService shipmentService;
    private final ShipwayTrackingRepository repository;

    /** A co-loader row. */
    public void apply(ShipwayTracking t, Track track, String courierName, UUID coLoaderId, Instant now) {
        apply(t, track, courierName, coLoaderId, null, now);
    }

    /**
     * Applies Shipway's answer for a row handed to {@code coLoaderId}, or (coLoaderId null) to the delivery user
     * {@code deliveryUserId}; a row given to anyone else since is left to staff.
     */
    public void apply(ShipwayTracking t, Track track, String courierName, UUID coLoaderId, UUID deliveryUserId, Instant now) {
        String code = track.code() == null ? "" : track.code().trim().toUpperCase(java.util.Locale.ROOT);
        t.setStatusCode(cut(code, 10));
        t.setStatusText(cut(track.text(), 255));
        t.setStatusAt(cut(track.time(), 40));
        t.setCheckedAt(now);
        t.setNextCheckAt(now.plus(RECHECK));
        if (courierName != null && !courierName.isBlank()) {
            t.setCourier(cut(courierName, 80));
        }
        t.setPushError(null);

        if (track.awb() != null && !track.awb().isBlank() && t.getAwb() != null
                && !noSpaces(track.awb()).equalsIgnoreCase(noSpaces(t.getAwb()))) {
            // Shipway is tracking another AWB under this order id: never act on someone else's parcel.
            t.setPushError(cut("Shipway reports AWB " + track.awb().trim() + ", not " + t.getAwb() + "; not applied.", 255));
            repository.save(t);
            return;
        }

        Shipment shipment = shipmentService.getById(t.getShipmentId());
        DeliveryAssignment assignment = shipmentService.getDeliveryAssignment(t.getShipmentId());
        boolean stillOurs = shipment.getStatus() == ShipmentStatus.OUT_FOR_DELIVERY && !shipment.isRto()
                && assignment != null && assignment.getStatus() != DeliveryAssignmentStatus.DELIVERED
                && (coLoaderId != null ? Objects.equals(assignment.getCoLoaderId(), coLoaderId)
                        : assignment.getCoLoaderId() == null && deliveryUserId != null
                        && Objects.equals(assignment.getDeliveryUserId(), deliveryUserId));
        if (!stillOurs) {
            t.setStoppedReason("STAFF_UPDATED");
            repository.save(t);
            return;
        }
        String courier = courierName == null || courierName.isBlank() ? "the courier" : courierName.trim();
        try {
            if ("DEL".equals(code)) {
                shipmentService.deliver(t.getShipmentId(), new DeliverCommand("Delivered by " + courier,
                        cut("Updated from Shipway: " + (track.text() == null ? "Delivered" : track.text().trim()), 500),
                        null, null, null, null, DeliveryProof.DROP, deliveredOn(track.time()),
                        com.courier.modules.shipment.domain.PodOverrideReason.COURIER_PARTNER,
                        "Delivered by " + courier + " per Shipway"));
                t.setOutcome(ShipwayOutcome.DELIVERED);
                t.setStoppedReason("DELIVERED");
            } else if (RETURNED.contains(code)) {
                shipmentService.returnToSender(t.getShipmentId(), "Returned by " + courier + " (Shipway)");
                t.setOutcome(ShipwayOutcome.RTO);
                t.setStoppedReason("RTO");
            } else if (FLAG.contains(code)) {
                t.setOutcome(ShipwayOutcome.FLAGGED);
            }
        } catch (BusinessRuleException e) {
            log.info("Shipway status {} for shipment {} could not be applied: {}", code, t.getShipmentId(), e.getMessage());
            t.setPushError(cut(e.getMessage(), 255));
        }
        repository.save(t);
    }

    /** Shipway drops the spaces a forwarder number was typed with (MNM  1737738 555 is MNM1737738555). */
    private static String noSpaces(String awb) {
        return awb.replaceAll("\\s+", "");
    }

    /** The partner's delivery date when Shipway's time can be read and it is before today; otherwise null (today). */
    static LocalDate deliveredOn(String time) {
        if (time == null || time.isBlank()) {
            return null;
        }
        String v = time.trim();
        try {
            return OffsetDateTime.parse(v).atZoneSameInstant(INDIA).toLocalDate();
        } catch (RuntimeException ignored) {
            // try the plain formats
        }
        for (DateTimeFormatter f : TIME_FORMATS) {
            try {
                return LocalDateTime.parse(v, f).toLocalDate();
            } catch (RuntimeException ignored) {
                // next format
            }
        }
        return null;
    }

    private static String cut(String v, int max) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        return s.length() > max ? s.substring(0, max) : s;
    }
}
