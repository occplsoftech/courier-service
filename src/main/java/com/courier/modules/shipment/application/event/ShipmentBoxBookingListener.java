package com.courier.modules.shipment.application.event;

import com.courier.modules.shipment.application.ShipmentBoxService;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Makes a new shipment's boxes once its booking has committed. A failure here never touches the booking: the boxes are
 *  made on the next read or scan instead. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShipmentBoxBookingListener {

    private final ShipmentBoxService boxes;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.Booked event) {
        try {
            CompanyContext.runAs(event.companyId(), () -> { boxes.ensure(event.shipmentId()); });
        } catch (RuntimeException e) {
            log.warn("Could not make the boxes of shipment {}: {}", event.shipmentId(), e.getMessage());
        }
    }
}
