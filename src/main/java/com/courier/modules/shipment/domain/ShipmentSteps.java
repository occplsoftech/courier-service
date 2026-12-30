package com.courier.modules.shipment.domain;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * How far a shipment really is, read from its status history. Taking a parcel off a loading sheet writes the status it
 * goes back to (IN_SCAN, BOOKED or READY_FOR_MANIFEST) as a new line, which read as a second arrival or booking.
 * The full history keeps every line; only the step views use this.
 */
public final class ShipmentSteps {

    /** Start of the line {@code ShipmentServiceImpl.detachFromManifest} writes. */
    public static final String REMOVED_PREFIX = "Removed from manifest";
    /** The line V287 added to the parcels an earlier removal had left stuck. */
    static final String REPAIRED = "Back at this branch for delivery (removed from manifest)";

    private ShipmentSteps() {
    }

    /** {@code history} (oldest first) without the loading sheets the parcel was taken off again, nor their removals. */
    public static List<ShipmentStatusHistory> withoutUndoneLoadingSheets(List<ShipmentStatusHistory> history) {
        List<ShipmentStatusHistory> kept = new ArrayList<>(history.size());
        for (ShipmentStatusHistory h : history) {
            String remarks = h.getRemarks() == null ? "" : h.getRemarks();
            if (h.getPreviousStatus() == ShipmentStatus.MANIFEST_CREATED && remarks.startsWith(REMOVED_PREFIX)) {
                for (int i = kept.size() - 1; i >= 0; i--) {
                    if (kept.get(i).getStatus() == ShipmentStatus.MANIFEST_CREATED) {
                        kept.remove(i);
                        break;
                    }
                }
            } else if (!remarks.equals(REPAIRED)) {
                kept.add(h);
            }
        }
        return kept;
    }

    /**
     * The latest line of each status that still holds. A new loading sheet starts a new trip: an earlier trip's
     * dispatch, arrival and delivery run are over and wait to happen again.
     */
    public static Map<ShipmentStatus, ShipmentStatusHistory> reached(List<ShipmentStatusHistory> history) {
        Map<ShipmentStatus, ShipmentStatusHistory> reached = new EnumMap<>(ShipmentStatus.class);
        for (ShipmentStatusHistory h : withoutUndoneLoadingSheets(history)) {
            if (h.getStatus() == ShipmentStatus.MANIFEST_CREATED) {
                reached.remove(ShipmentStatus.DISPATCHED);
                reached.remove(ShipmentStatus.IN_SCAN);
                reached.remove(ShipmentStatus.OUT_FOR_DELIVERY);
            }
            reached.put(h.getStatus(), h);
        }
        return reached;
    }
}
