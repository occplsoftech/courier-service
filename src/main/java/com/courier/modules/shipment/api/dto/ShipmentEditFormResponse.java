package com.courier.modules.shipment.api.dto;

import com.courier.modules.charge.domain.BookingChargeCode;
import com.courier.modules.ewaybill.application.command.EwayBillDataCommand;
import com.courier.modules.shipment.domain.BookedVia;
import com.courier.modules.shipment.domain.ShipmentPayment;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What a booking screen needs, beyond the shipment itself, to show a saved shipment for editing. */
@Schema(name = "ShipmentEditFormResponse")
public record ShipmentEditFormResponse(
        @Schema(description = "The booking screen that edits it: SHIPMENT_BOOKING, BUSINESS_BOOKING, MSRTC, QUICK, CASH or CREDIT")
        BookedVia screen,
        @Schema(description = "How it was booked; null on an older booking") BookedVia bookedVia,
        @Schema(description = "Its price was agreed outside the rate card, so an edit does not re-price it") boolean priceKept,
        @Schema(description = "Fields that cannot be changed, each with the reason") Map<String, String> locks,
        @Schema(description = "What to know before changing the amount") List<String> warnings,
        UUID businessCustomerId,
        String businessCustomerName,
        @Schema(description = "Ticked Charges Master charges, without the automatic fuel surcharge") List<ChargeLine> chargeLines,
        @Schema(description = "Other Charges as typed: without the Charges Master lines and fuel") BigDecimal typedOtherCharges,
        BigDecimal netAmount,
        @Schema(description = "The calculated amount when the final amount was typed; null otherwise") BigDecimal systemNetAmount,
        String finalAmountReason,
        BigDecimal odaCharge,
        BigDecimal doorDeliveryCharge,
        BigDecimal appointmentDeliveryCharge,
        BigDecimal ratePerKgOverride,
        BigDecimal appliedFreightFactor,
        ShipmentPayment.Method paymentMethod,
        ShipmentPayment.Status paymentStatus,
        String paymentReference,
        List<UUID> crossingBranchIds,
        BigDecimal crossingCharge,
        String ewayBillStatus,
        EwayBillDataCommand ewayBill
) {
    public record ChargeLine(BookingChargeCode code, BigDecimal amount) {
    }
}
