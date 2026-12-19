package com.courier.modules.vendorbilling.costing;

import com.courier.modules.pickup.domain.PickupRequestRepository;
import com.courier.modules.pickup.domain.PickupShipmentLinked;
import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.vendorbilling.domain.CostLineRepository;
import com.courier.modules.vendorbilling.domain.CostSourceType;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.UUID;

/**
 * Writes partner cost lines at the handovers, after the operation commits so pricing never blocks or undoes it:
 * manifest dispatched to a co-loader (linehaul), shipment delivered by a vendor or co-loader (last mile), PDP pickup
 * booked (first mile, or reverse pickup), return to sender (RTO, billable once back at the booking branch). A cancelled shipment reverses its open pickup and delivery lines. Runs alongside PDP earnings
 * until PDP billing is retired.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CostLineListener {

    private final CostLineService costLines;
    private final CostLineRepository lines;
    private final ShipmentRepository shipments;
    private final PickupRequestRepository pickups;

    /** One event per shipment of the manifest: the first prices the whole manifest, the rest find it done. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.Dispatched e) {
        run(e.companyId(), "dispatch of shipment " + e.shipmentId(), () -> shipments.findByIdWithinCompany(e.shipmentId(), e.companyId())
                .map(s -> s.getManifestId())
                .filter(m -> lines.findBySource(e.companyId(), CostSourceType.MANIFEST_DISPATCH, m).isEmpty())
                .ifPresent(m -> costLines.record(CostSourceType.MANIFEST_DISPATCH, m)));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.Delivered e) {
        run(e.companyId(), "delivery of shipment " + e.shipmentId(), () -> costLines.record(CostSourceType.DELIVERY, e.shipmentId()));
    }

    /** A delivery taken back: the vendor's open delivery line is no longer owed. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.DeliveryUndone e) {
        run(e.companyId(), "undone delivery of shipment " + e.shipmentNumber(),
                () -> costLines.reverseDelivery(e.shipmentId(), "Delivery of shipment " + e.shipmentNumber() + " undone: " + e.reason()));
    }

    /** A portal booking's parcel collected by the partner. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.PickedUp e) {
        run(e.companyId(), "pickup of shipment " + e.shipmentId(), () -> pickups.findByShipment(e.companyId(), e.shipmentId())
                .ifPresent(p -> costLines.record(CostSourceType.PICKUP, p.getId())));
    }

    /** Goods collected by the partner, then booked. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(PickupShipmentLinked e) {
        run(e.companyId(), "pickup " + e.pickupNo(), () -> costLines.record(CostSourceType.PICKUP, e.pickupId()));
    }

    /** Return to sender started: an RTO line for the partner holding the parcel, provisional until it is back with us. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.RtoStarted e) {
        run(e.companyId(), "return of " + e.shipmentNumber(), () -> costLines.confirmRto(e.shipmentId()));
    }

    /** The returning parcel was scanned in at its booking branch: its RTO line becomes billable. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.RtoReceived e) {
        run(e.companyId(), "return of shipment " + e.shipmentId(), () -> costLines.confirmRto(e.shipmentId()));
    }

    /** Handed back to the sender (covers a return whose in-scan was missed). */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.Returned e) {
        run(e.companyId(), "return of shipment " + e.shipmentId(), () -> costLines.confirmRto(e.shipmentId()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.Cancelled e) {
        run(e.companyId(), "cancellation of " + e.shipmentNumber(),
                () -> costLines.reverseForShipment(e.shipmentId(), "Shipment " + e.shipmentNumber() + " was cancelled."));
    }

    private static void run(UUID companyId, String what, Runnable work) {
        try {
            CompanyContext.runAs(companyId, work);
        } catch (RuntimeException ex) {
            log.warn("Could not write partner cost lines for {}: {}", what, ex.getMessage());
        }
    }
}
