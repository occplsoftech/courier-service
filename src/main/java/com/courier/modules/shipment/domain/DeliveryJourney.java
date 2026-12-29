package com.courier.modules.shipment.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the status alone does not say about a step of the timeline: a failed delivery attempt is stored as IN_SCAN and
 * the way back to the sender (RTO) reuses READY_FOR_MANIFEST, DISPATCHED and IN_SCAN, so both looked like ordinary
 * movement. Read from the lines {@code ShipmentServiceImpl} writes, so shipments already in the system show it too.
 *
 * <p>{@link Step#title} and {@link Step#reason} are safe for the public tracking page: the reason is only ever one of
 * {@link UndeliveredReason}'s own labels. Free text (a staff note, a return reason) can name a person or the outside
 * courier and is never copied here.
 */
public final class DeliveryJourney {

    public enum Kind { UNDELIVERED, REATTEMPT, RTO_STARTED, RTO_MOVING, RTO_RECEIVED, RETURNED }

    /** @param attempt the delivery attempt this step belongs to; null for a step of the return */
    public record Step(Kind kind, String title, String reason, Integer attempt) {
    }

    public static final String UNDELIVERED_PREFIX = "Delivery attempt ";
    public static final String RTO_STARTED_PREFIX = "Return to sender started";
    private static final Pattern FAILED = Pattern.compile("^" + UNDELIVERED_PREFIX + "(\\d+) failed: (.*)$", Pattern.DOTALL);

    private DeliveryJourney() {
    }

    /** One entry per history row, in the same order; null where the status already says it all. {@code history} is oldest first. */
    public static List<Step> of(List<ShipmentStatusHistory> history) {
        List<Step> steps = new ArrayList<>(history.size());
        int failed = 0;
        boolean returning = false;
        for (ShipmentStatusHistory h : history) {
            String remarks = h.getRemarks() == null ? "" : h.getRemarks();
            Matcher m = FAILED.matcher(remarks);
            Step step = null;
            if (h.getStatus() == ShipmentStatus.IN_SCAN && m.matches()) {
                failed = Integer.parseInt(m.group(1));
                step = new Step(Kind.UNDELIVERED, "Undelivered (attempt " + failed + ")", reasonLabel(m.group(2)), failed);
            } else if (remarks.startsWith(RTO_STARTED_PREFIX)) {
                returning = true;
                step = new Step(Kind.RTO_STARTED, "Return to sender started (RTO)", null, null);
            } else if (h.getStatus() == ShipmentStatus.RETURNED) {
                step = new Step(Kind.RETURNED, "Returned to sender", null, null);
            } else if (h.getStatus() == ShipmentStatus.OUT_FOR_DELIVERY || h.getStatus() == ShipmentStatus.DELIVERED) {
                returning = false; // an admin's correction can take a parcel out of its return
                if (failed > 0 && h.getStatus() == ShipmentStatus.OUT_FOR_DELIVERY) {
                    step = new Step(Kind.REATTEMPT, "Out for delivery again (attempt " + (failed + 1) + ")", null, failed + 1);
                }
            } else if (returning) {
                step = switch (h.getStatus()) {
                    case MANIFEST_CREATED -> new Step(Kind.RTO_MOVING, "Return: ready to leave", null, null);
                    case DISPATCHED -> new Step(Kind.RTO_MOVING, "Return: on the way back", null, null);
                    case READY_FOR_MANIFEST -> new Step(Kind.RTO_RECEIVED, "Return: at a branch on the way back", null, null);
                    case IN_SCAN -> new Step(Kind.RTO_RECEIVED, "Return: back at the booking branch", null, null);
                    default -> null;
                };
            }
            steps.add(step);
        }
        return steps;
    }

    /** What the shipment's status should read as now, or null when the status itself is right. */
    public static Step current(Shipment s) {
        if (s.isRto() && s.getStatus() != ShipmentStatus.RETURNED && s.getStatus() != ShipmentStatus.DELIVERED
                && s.getStatus() != ShipmentStatus.CANCELLED) {
            return new Step(Kind.RTO_MOVING, "Returning to sender (RTO)", null, null);
        }
        if (s.isUndeliveredOpen() && s.getStatus() == ShipmentStatus.IN_SCAN) {
            return new Step(Kind.UNDELIVERED, "Undelivered (attempt " + s.getFailedAttempts() + ")",
                    s.getUndeliveredReason() == null ? null : s.getUndeliveredReason().getLabel(), s.getFailedAttempts());
        }
        return null;
    }

    /** The fixed label the line starts with; the staff's own note after it is left out. */
    private static String reasonLabel(String text) {
        for (UndeliveredReason r : UndeliveredReason.values()) {
            if (r != UndeliveredReason.OTHER && (text.equals(r.getLabel()) || text.startsWith(r.getLabel() + " ("))) {
                return r.getLabel();
            }
        }
        return null;
    }
}
