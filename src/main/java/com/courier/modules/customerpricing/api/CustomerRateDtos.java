package com.courier.modules.customerpricing.api;

import com.courier.modules.customerpricing.domain.ZoneStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Wire contract of {@code /api/v1/customer-rates}. */
public final class CustomerRateDtos {

    private CustomerRateDtos() {
    }

    public record SlabRequest(
            @NotNull @DecimalMin("0") BigDecimal minWeight,
            @DecimalMin(value = "0", inclusive = false) BigDecimal maxWeight,
            @NotNull @DecimalMin("0") BigDecimal ratePerKg,
            Boolean fixedRate) {
    }

    /** Full replacement of a zone's rate card. {@code version} is required only when one exists. */
    public record SaveRequest(
            @DecimalMin("0") BigDecimal minChargeableWeight,
            @DecimalMin("0") BigDecimal docketCharge,
            @DecimalMin("0") BigDecimal mathadiCharge,
            @DecimalMin("0") BigDecimal packCharge,
            @DecimalMin("0") BigDecimal odaCharge,
            @DecimalMin("0") @DecimalMax("100") BigDecimal fuelSurchargePercent,
            @DecimalMin("0") @DecimalMax("100") BigDecimal fovPercent,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            @Valid List<SlabRequest> slabs,
            @PositiveOrZero Long version,
            @DecimalMin("0") BigDecimal minFreight,
            com.courier.modules.customerpricing.domain.SlabMode slabMode,
            @io.swagger.v3.oas.annotations.media.Schema(description = "Freight per package: when set (> 0), freight = packages x this "
                    + "rate instead of the weight slabs (which may then be empty). Blank or 0 = price by weight.")
            @DecimalMin("0") BigDecimal ratePerPackage) {
    }

    public record SlabResponse(UUID id, BigDecimal minWeight, BigDecimal maxWeight, BigDecimal ratePerKg, boolean fixedRate) {
    }

    public record RateResponse(
            UUID id, UUID zoneId, String zoneName, UUID customerId, String customerName,
            BigDecimal minChargeableWeight, BigDecimal docketCharge, BigDecimal mathadiCharge,
            BigDecimal packCharge, BigDecimal odaCharge, BigDecimal fuelSurchargePercent, BigDecimal fovPercent,
            LocalDate effectiveFrom, LocalDate effectiveTo, ZoneStatus status,
            UUID serviceTypeId, String serviceTypeCode, String serviceTypeName,
            List<SlabResponse> slabs, Instant createdDate, Instant updatedDate, Long version,
            BigDecimal minFreight, com.courier.modules.customerpricing.domain.SlabMode slabMode, BigDecimal ratePerPackage) {
    }

    public record CalculateRequest(
            @NotNull UUID customerId,
            @NotNull UUID districtId,
            UUID cityId,
            @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal actualWeight,
            @DecimalMin("0") BigDecimal declaredValue,
            boolean odaApplicable,
            LocalDate bookingDate,
            UUID serviceTypeId,
            @io.swagger.v3.oas.annotations.media.Schema(description = "Number of packages (a per-package card); default 1")
            @jakarta.validation.constraints.Min(1) Integer packages) {
    }

    public record CalculateResponse(
            UUID zoneId, String zoneName, BigDecimal actualWeight, BigDecimal chargeableWeight,
            BigDecimal ratePerKg, BigDecimal freight, BigDecimal docketCharge, BigDecimal mathadiCharge,
            BigDecimal packCharge, BigDecimal odaCharge, BigDecimal fuelSurcharge, BigDecimal fovCharge,
            BigDecimal total, boolean fixedRate, boolean tiered, boolean minFreightApplied,
            BigDecimal ratePerPackage, Integer packages) {
    }
}
