package com.courier.modules.customerportal.rates.application;

import com.courier.modules.shipment.application.event.ShipmentEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** The delivery person recorded an installation that was charged: debit the wallet-paid portal booking it came from (V218). */
@Component
@RequiredArgsConstructor
public class PortalInstallationListener {

    private final PortalInstallationChargeService charges;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(ShipmentEvent.InstallationCharged event) {
        charges.chargeForShipment(event.companyId(), event.shipmentId(), event.amount());
    }
}
