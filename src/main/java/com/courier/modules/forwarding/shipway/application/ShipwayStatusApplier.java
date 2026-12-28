package com.courier.modules.forwarding.shipway.application;

import com.courier.modules.forwarding.shipway.domain.ShipwayOutcome;
import com.courier.modules.forwarding.shipway.domain.ShipwayTracking;
import com.courier.modules.forwarding.shipway.domain.ShipwayTrackingRepository;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayClient.Track;
import com.courier.modules.forwarding.shipway.infrastructure.ShipwayTimes;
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
    private static final Set<String> RETURNED = Set.of("RTO", "RTD");
    private static final Set<String> FLAG = Set.of("CAN", "LOST");
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    private static final java.time.format.DateTimeFormatter DAY = java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final String OTHER_PARCEL = "Shipway reports AWB ";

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
            t.setPushError(cut(OTHER_PARCEL + track.awb().trim() + ", not " + t.getAwb() + "; not applied.", 255));
            repository.save(t);
            return;
        }

        journey(t, track);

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
                LocalDate delivered = deliveredOn(track.time());
                if (delivered != null && shipment.getBookingDate() != null && delivered.isBefore(shipment.getBookingDate())) {
                    // Couriers use their numbers again: a delivery before we even booked it is an older parcel's.
                    throw new BusinessRuleException("Shipway says delivered on " + DAY.format(delivered)
                            + ", before this shipment was booked; not applied. Check the forwarding number.");
                }
                // A DRS made after the courier had already delivered: our delivery cannot be dated before the DRS, so it takes the
                // DRS date and the remark keeps the courier's own.
                LocalDate wentOut = assignment.getAssignedAt() == null ? null
                        : assignment.getAssignedAt().atZone(ShipwayTimes.INDIA).toLocalDate();
                boolean late = delivered != null && wentOut != null && delivered.isBefore(wentOut);
                String remark = "Updated from Shipway: " + (track.text() == null ? "Delivered" : track.text().trim());
                shipmentService.deliver(t.getShipmentId(), new DeliverCommand("Delivered by " + courier,
                        late ? cut(remark, 400) + " (delivered on " + DAY.format(delivered) + ", before the DRS was made)" : cut(remark, 500),
                        null, null, null, null, DeliveryProof.DROP, late ? wentOut : delivered,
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

    /** Whether Shipway's last answer was about another AWB, so its status is not this shipment's. */
    static boolean otherParcel(ShipwayTracking t) {
        return t.getPushError() != null && t.getPushError().startsWith(OTHER_PARCEL);
    }

    /** Shipway drops the spaces a forwarder number was typed with (MNM  1737738 555 is MNM1737738555). */
    private static String noSpaces(String awb) {
        return awb.replaceAll("\\s+", "");
    }

    /** The partner's delivery date when Shipway's time can be read and it is before today; otherwise null (today). */
    static LocalDate deliveredOn(String time) {
        java.time.LocalDateTime at = ShipwayTimes.parse(time);
        return at == null ? null : at.toLocalDate();
    }

    /** The courier's scans as stored; an answer without any keeps the ones already known. */
    private static void journey(ShipwayTracking t, Track track) {
        t.setExpectedOn(cut(track.expectedOn(), 40));
        // A link cut short would lead nowhere.
        t.setTrackingUrl(track.trackingUrl() != null && track.trackingUrl().length() <= 500 ? track.trackingUrl() : null);
        if (track.scans().isEmpty() && track.location() == null) {
            return;
        }
        t.setLocation(cut(track.location(), 160));
        try {
            t.setScans(JSON.writeValueAsString(track.scans()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            log.warn("Shipway scans of shipment {} could not be saved", t.getShipmentId());
        }
    }

    private static String cut(String v, int max) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        return s.length() > max ? s.substring(0, max) : s;
    }
}
