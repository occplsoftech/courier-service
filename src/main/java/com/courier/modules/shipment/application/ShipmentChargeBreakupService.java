package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Keeps a booking's rate-card docket, mathadi and packing charges apart on its charge row (V280), for the tax invoice's
 * columns. Used after a customer-portal booking is issued: the portal quotes them separately but books them as one
 * handling charge, which stays as it is (totals and reports are unchanged).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShipmentChargeBreakupService {

    private final ShipmentChargeRepository charges;

    /** Null leaves that charge unknown. Does nothing when the shipment has no charge row. */
    @Transactional
    public void recordCardCharges(UUID companyId, UUID shipmentId, BigDecimal docket, BigDecimal mathadi, BigDecimal packing) {
        if (docket == null && mathadi == null && packing == null) {
            return;
        }
        charges.findByShipmentIdWithinCompany(shipmentId, companyId).ifPresentOrElse(c -> {
            c.setDocketCharge(docket);
            c.setMathadiCharge(mathadi);
            c.setPackingCharge(packing);
            charges.save(c);
        }, () -> log.warn("No charge row for shipment {}: docket/mathadi/packing not kept apart", shipmentId));
    }
}
