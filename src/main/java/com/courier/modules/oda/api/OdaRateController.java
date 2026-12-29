package com.courier.modules.oda.api;

import com.courier.modules.oda.application.OdaChargeService;
import com.courier.modules.oda.application.OdaRateService;
import com.courier.modules.oda.application.OdaRateService.Card;
import com.courier.modules.oda.application.OdaRateService.CardInput;
import com.courier.modules.oda.application.OdaRateService.ImportResult;
import com.courier.modules.pricing.domain.ChargeableWeightCalculator;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** ODA charges by distance and weight, for the company and per business customer. {@code COMPANY_ADMIN} throughout. */
@RestController
@RequestMapping("/api/v1/oda-rates")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "ODA Charges", description = "ODA rates by distance and weight, per company or business customer and service")
public class OdaRateController {

    private static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final OdaRateService service;
    private final OdaChargeService charges;

    public record CopyRequest(@NotNull UUID fromCustomerId, @NotNull List<UUID> toCustomerIds) {
    }

    public record CheckRequest(UUID customerId, UUID serviceTypeId,
                               @NotNull @Pattern(regexp = "[1-9]\\d{5}", message = "Enter a 6-digit pincode") String pincode,
                               @NotNull @DecimalMin(value = "0.001", message = "Enter the weight in kg, above 0")
                               @DecimalMax(value = "100000", message = "The weight is too high") BigDecimal weightKg) {
    }

    /** {@code configured} false: no ODA rates apply, so the rate card's own ODA charge (if any) does. */
    public record CheckResponse(boolean configured, boolean oda, Integer distanceKm, BigDecimal chargeableKg, BigDecimal amount, String note) {
    }

    @GetMapping
    @Operation(summary = "Every ODA rate card", description = "The company's (`customerId` null) first, then the customers'. "
            + "`serviceTypeId` null = all services.")
    public ApiResponse<List<Card>> list() {
        return ApiResponse.success(service.list());
    }

    @PutMapping
    @Operation(summary = "Save one ODA rate card", description = "Creates or replaces the card of this customer (null = the company) and "
            + "service (null = all). `mode` TABLE needs `table`, PERCENT `percent` (-20 = 20% less); COMPANY and NONE neither. The last "
            + "distance and weight slab is null (above). A rate is `300`, `7/kg` or `7/kg min 500`.")
    public ApiResponse<Card> save(@RequestBody CardInput input) {
        return ApiResponse.success(service.save(input), "ODA rates saved");
    }

    @DeleteMapping
    @Operation(summary = "Remove one ODA rate card", description = "What applies without it applies again.")
    public ApiResponse<Void> remove(@RequestParam(required = false) UUID customerId, @RequestParam(required = false) UUID serviceTypeId) {
        service.remove(customerId, serviceTypeId);
        return ApiResponse.success(null, "ODA rates removed");
    }

    @PostMapping("/copy")
    @Operation(summary = "Copy a customer's ODA rates to other customers", description = "Replaces all the ODA rates those customers have.")
    public ApiResponse<Integer> copy(@Valid @RequestBody CopyRequest r) {
        int n = service.copy(r.fromCustomerId(), r.toCustomerIds());
        return ApiResponse.success(n, "ODA rates copied to %d customer(s)".formatted(n));
    }

    @PostMapping("/check")
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    @Operation(summary = "The ODA charge for a pincode and weight", description = "As a booking of a parcel works it out.")
    public ApiResponse<CheckResponse> check(@Valid @RequestBody CheckRequest r) {
        BigDecimal kg = ChargeableWeightCalculator.charged(r.weightKg(), false);
        // Both ends the same: a reverse pickup reads its pickup pincode.
        return ApiResponse.success(charges.charge(new OdaChargeService.Shipment(r.customerId(), r.serviceTypeId(), false, r.pincode(),
                        r.pincode(), kg, false))
                .map(c -> new CheckResponse(true, c.oda(), c.distanceKm(), kg, c.amount(), c.note()))
                .orElse(new CheckResponse(false, false, null, kg, null, null)));
    }

    @GetMapping("/excel")
    @Operation(summary = "The ODA rates as Excel", description = "In the upload's layout, with every active business customer. "
            + "`template` true gives the same sheet with no amounts, to fill.")
    public ResponseEntity<byte[]> export(@RequestParam(defaultValue = "false") boolean template) {
        return ResponseEntity.ok().contentType(XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename((template ? "oda-charges-template" : "oda-charges-" + LocalDate.now()) + ".xlsx").build().toString())
                .body(template ? service.template() : service.export());
    }

    @PostMapping(value = "/excel", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload ODA rates", description = "`apply` false (default) only checks. All or nothing: with any error nothing is saved.")
    public ApiResponse<ImportResult> upload(@RequestParam("file") MultipartFile file, @RequestParam(defaultValue = "false") boolean apply) {
        try {
            ImportResult r = service.importSheet(file.getBytes(), apply);
            return ApiResponse.success(r, r.saved() ? "ODA rates saved" : "Sheet checked");
        } catch (IOException e) {
            throw new BusinessRuleException("The file could not be read. Choose it again.");
        }
    }
}
