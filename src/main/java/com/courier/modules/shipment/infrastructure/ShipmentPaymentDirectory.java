package com.courier.modules.shipment.infrastructure;

import com.courier.modules.finance.domain.ShipmentPaymentPort;
import com.courier.modules.shipment.domain.ShipmentPayment;
import com.courier.modules.shipment.domain.ShipmentPaymentRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Answers Finance's {@link ShipmentPaymentPort} from {@code shipment_payments} (V236). */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShipmentPaymentDirectory implements ShipmentPaymentPort {

    private final ShipmentPaymentRepository payments;
    private final ShipmentRepository shipments;
    private final AuditService auditService;

    @Override
    @Transactional(readOnly = true)
    public Optional<Due> find(UUID companyId, String shipmentNumber) {
        return payments.findByShipmentNumberWithinCompany(shipmentNumber, companyId).map(p -> new Due(
                p.getShipmentNumber(), p.getBookingBranchId(), p.getAmount(), !p.isPaid(),
                shipments.findById(p.getShipmentId()).map(s -> s.getStatus() == ShipmentStatus.CANCELLED).orElse(false)));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void settle(UUID companyId, String shipmentNumber, UUID handoverId, BigDecimal amount) {
        payments.findByShipmentNumberWithinCompany(shipmentNumber, companyId)
                .filter(p -> !p.isPaid())
                .ifPresent(p -> {
                    p.setStatus(ShipmentPayment.Status.PAID);
                    p.setPaidAmount(amount);
                    p.setPaidAt(Instant.now());
                    p.setSettledByHandoverId(handoverId);
                    payments.save(p);
                    log.info("Shipment {} payment settled by cash handover {} ({})", p.getShipmentNumber(), handoverId, amount);
                    auditService.record(AuditAction.SHIPMENT_PAYMENT_RECEIVED, "ShipmentPayment", p.getId(),
                            Map.of("shipmentNumber", p.getShipmentNumber(), "amount", amount.toPlainString(),
                                    "cashHandoverId", handoverId.toString()));
                });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void unsettle(UUID companyId, String shipmentNumber, UUID handoverId) {
        payments.findByShipmentNumberWithinCompany(shipmentNumber, companyId)
                .filter(p -> handoverId.equals(p.getSettledByHandoverId()))
                .ifPresent(p -> {
                    p.setStatus(ShipmentPayment.Status.PENDING);
                    p.setPaidAmount(null);
                    p.setPaidAt(null);
                    p.setSettledByHandoverId(null);
                    payments.save(p);
                    log.info("Shipment {} payment pending again: cash handover {} voided", p.getShipmentNumber(), handoverId);
                });
    }
}
