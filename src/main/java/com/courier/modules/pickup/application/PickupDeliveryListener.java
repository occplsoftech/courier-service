package com.courier.modules.pickup.application;

import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Finishes the pickup request of a parcel that went straight out for delivery, after that commits so it never blocks it. */
@Slf4j
@Component
@RequiredArgsConstructor
public class PickupDeliveryListener {

    private final PickupService pickupService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.OutForDelivery event) {
        try {
            CompanyContext.runAs(event.companyId(), () -> pickupService.closeOutForDelivery(event.shipmentId()));
        } catch (RuntimeException e) {
            log.warn("Could not close the pickup of shipment {}: {}", event.shipmentId(), e.getMessage());
        }
    }
}
