package com.courier.modules.shipment.domain;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Shipments of one booking branch, delivery branch, status and payment mode, added up by the database.
 *
 * @param charged how many of them have a charge record
 */
public record ShipmentTotals(UUID bookingBranchId, UUID deliveryBranchId, ShipmentStatus status, UUID paymentModeId,
                             long shipments, long charged, BigDecimal chargeableWeight, BigDecimal netAmount,
                             BigDecimal commissionOnBasicFreight, BigDecimal branchCommissionOnOtherAmount,
                             BigDecimal companyCommissionOnBasicFreight, BigDecimal totalCommission,
                             BigDecimal odaCharge, BigDecimal otherCharges) {

    /** Pieces of the shipments of one booking branch, delivery branch, status and payment mode. */
    public record Pieces(UUID bookingBranchId, UUID deliveryBranchId, ShipmentStatus status, UUID paymentModeId,
                         long quantity) {
    }
}
