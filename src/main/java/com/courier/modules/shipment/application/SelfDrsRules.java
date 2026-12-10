package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentStatus;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Whether a delivery boy may put one shipment on his own DRS ("Make my DRS" in the app). Only shipments at his
 * branch: booked there for local delivery (the same rule office staff use for a local DRS), or in-scanned there.
 */
final class SelfDrsRules {

    enum Kind { LOCAL_BOOKING, IN_SCANNED }

    /** {@code reason == null} means it may be taken; {@code kind} says why. {@code mine}: already on the caller's DRS. */
    record Verdict(Kind kind, String reason, boolean mine) {
        Verdict(Kind kind, String reason) {
            this(kind, reason, false);
        }

        boolean ok() {
            return reason == null;
        }

        static Verdict no(String reason) {
            return new Verdict(null, reason);
        }
    }

    private SelfDrsRules() {
    }

    static Verdict judge(Shipment s, UUID branchId, UUID callerId, Optional<DeliveryAssignment> current) {
        if (s.isRto()) {
            return Verdict.no("Being returned to the sender.");
        }
        ShipmentStatus status = s.getStatus();
        switch (status) {
            case DELIVERED:
                return Verdict.no("Already delivered.");
            case CANCELLED:
                return Verdict.no("Cancelled.");
            case RETURNED:
                return Verdict.no("Returned.");
            case OUT_FOR_DELIVERY:
                boolean mine = current.map(a -> callerId.equals(a.getDeliveryUserId())).orElse(false);
                return mine ? new Verdict(null, "Already on your DRS.", true) : Verdict.no("Already on another DRS.");
            case IN_SCAN:
                return Objects.equals(s.getDeliveryBranchId(), branchId)
                        ? new Verdict(Kind.IN_SCANNED, null) : Verdict.no("Not at your branch.");
            default:
                break;
        }
        if (ShipmentServiceImpl.localAtBookingBranch(s)) {
            return Objects.equals(s.getBookingBranchId(), branchId)
                    ? new Verdict(Kind.LOCAL_BOOKING, null) : Verdict.no("Not at your branch.");
        }
        boolean here = Objects.equals(s.getBookingBranchId(), branchId) || Objects.equals(s.getDeliveryBranchId(), branchId);
        return Verdict.no(here ? "Not ready for delivery (" + status + ")." : "Not at your branch.");
    }
}
