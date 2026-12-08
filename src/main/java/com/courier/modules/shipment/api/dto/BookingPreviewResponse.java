package com.courier.modules.shipment.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

/** What a booking would cost. See {@code POST /api/v1/shipments/preview}. */
@Schema(name = "BookingPreviewResponse", description = "Weights and charges of a booking that was not saved")
public record BookingPreviewResponse(
        @Schema(description = "The same breakup the booked shipment's /charges will show; shipmentId is null.")
        ShipmentChargeResponse charges,
        BigDecimal actualWeight, BigDecimal volumetricWeight, BigDecimal chargeableWeight,
        String destinationCityName, String weightSlabLabel, BigDecimal ratePerKg,
        @Schema(description = "The invoice value needs an E-Way Bill: booking is refused without its invoice number and date.")
        boolean ewayBillRequired,
        @Schema(description = "Whether the branch wallet covers the net amount. Null when the wallet does not pay this booking.")
        Boolean walletSufficient,
        @Schema(description = "The branch wallet's available balance. Null when the wallet does not pay this booking.")
        BigDecimal walletAvailable
) {
}
