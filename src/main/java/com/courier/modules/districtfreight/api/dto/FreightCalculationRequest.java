package com.courier.modules.districtfreight.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Schema(name = "FreightCalculationRequest", description = "From Station + destination pincode (+ optional Area) + chargeable weight")
public record FreightCalculationRequest(
        @NotNull UUID bookingBranchId,
        @NotBlank String destinationPincode,
        @Schema(description = "The specific Area of destinationPincode the operator picked, if any. "
                + "Resolves District/ODA off that exact pincode-area link rather than the pincode's legacy single area.")
        UUID destinationAreaId,
        @NotNull @DecimalMin(value = "0.001", message = "Weight must be greater than zero") BigDecimal chargeableWeight,
        @Schema(description = "A Business Customer — when it has an ACTIVE pricing zone covering the "
                + "destination, freight is priced from that zone's rate card instead.")
        UUID businessCustomerId,
        @Schema(description = "Declared value — basis of the zone rate's FOV %. Used only with businessCustomerId.")
        @DecimalMin("0") BigDecimal declaredValue,
        @Schema(description = "Service type and package type of the booking. With both set, a company zone tariff that "
                + "covers the booking branch's pincode prices the freight (after a Business Customer's own zone).")
        UUID serviceTypeId,
        UUID packageTypeId,
        @Schema(description = "Pieces, for per-piece tariff charges. Default 1.")
        @Positive Integer numberOfPackages,
        @Schema(description = "Picks the rate card valid on that date. Default today.")
        LocalDate bookingDate,
        @Schema(description = "Consignor (sender) pincode. With businessCustomerId, the customer's rates price from "
                + "it instead of the booking branch's pincode.")
        @Pattern(regexp = "\\d{6}", message = "Enter a 6-digit pincode") String originPincode,
        @Schema(description = "A Reverse Shipment (return pickup) for businessCustomerId: priced as the same parcel the other way, "
                + "from destinationPincode to originPincode. The ODA charge goes by originPincode, where it is picked up. Default false.")
        Boolean reversePickup
) {
}
