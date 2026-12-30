package com.courier.modules.districtfreight.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.UUID;

@Schema(name = "FreightCalculationResponse", description = "District Level Freight's own breakdown for one booking")
public record FreightCalculationResponse(
        UUID matchedFreightId,
        UUID bookingBranchId, String bookingBranchCode, String bookingBranchName,
        UUID districtId, String districtCode, String districtName,
        String destinationPincode,
        @Schema(description = "The destination pincode/area's resolved city — shown at "
                + "booking instead of a Delivery Branch picker")
        String destinationCityName,
        BigDecimal chargeableWeight,
        String weightSlabLabel,
        BigDecimal ratePerKg,
        BigDecimal baseFreight,
        boolean odaApplicable,
        BigDecimal odaCharge,
        BigDecimal totalFreight,
        @Schema(description = "Set when a Business Customer pricing zone priced this booking instead "
                + "of District Level Freight; weightSlabLabel then names the zone")
        String customerZoneName,
        @Schema(description = "Zone rate's docket + mathadi + pack + fuel + FOV — the minimum Other "
                + "Charges for the booking. Zero when District Level Freight priced it")
        BigDecimal customerExtraCharges,
        @Schema(description = "Destination pincode's delivery time in hours for the booking's service "
                + "(document, surface or air network), when the pincode master has it")
        Integer tatHours,
        @Schema(description = "True when a Business Customer has no rate of their own for this service and lane "
                + "(no imported rate structure, no zone rate), so the company zone tariff or District Level Freight "
                + "priced it at the default rate. The booking is still allowed; the shipment is marked. Always false "
                + "for a cash booking (no businessCustomerId) and when the customer's own rates priced it")
        boolean defaultRate,
        @Schema(description = "True when no rate is set up for this customer, service and destination and the company "
                + "allows credit bookings without one: the amounts are zero and the booking is saved as rate pending")
        boolean ratePending,
        @Schema(description = "Why there is no rate; null unless ratePending")
        String ratePendingReason,
        @Schema(description = "How the ODA charge was worked out from the ODA rates, or why an ODA pincode has none; "
                + "null when they do not apply")
        String odaNote
) {
}
