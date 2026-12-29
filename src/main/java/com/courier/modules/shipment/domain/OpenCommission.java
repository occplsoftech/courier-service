package com.courier.modules.shipment.domain;

import java.math.BigDecimal;
import java.util.UUID;

/** The branch commission on one booking branch's shipments of one status and payment mode, added up by the database. */
public record OpenCommission(UUID bookingBranchId, ShipmentStatus status, UUID paymentModeId,
                             BigDecimal onBasicFreight, BigDecimal onOtherAmount) {

    public BigDecimal total() {
        return (onBasicFreight == null ? BigDecimal.ZERO : onBasicFreight)
                .add(onOtherAmount == null ? BigDecimal.ZERO : onOtherAmount);
    }
}
