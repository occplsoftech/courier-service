package com.courier.modules.charge.api;

import com.courier.modules.charge.application.BookingChargeService;
import com.courier.modules.charge.application.BookingChargeService.ChargeRow;
import com.courier.modules.charge.application.BookingChargeService.ChargeRowInput;
import com.courier.modules.charge.application.BookingChargeService.CustomerRate;
import com.courier.modules.charge.application.BookingChargeService.Line;
import com.courier.modules.charge.application.BookingChargeService.Quote;
import com.courier.modules.charge.application.BookingChargeService.Settings;
import com.courier.modules.charge.application.BookingChargeService.Rate;
import com.courier.modules.charge.application.BookingChargeService.RateInput;
import com.courier.modules.charge.application.ChargeSheetService;
import com.courier.modules.charge.domain.BookingChargeCode;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Charges Master (V192): booking charges the clerk can add, per company and per business customer. */
@RestController
@RequestMapping("/api/v1/booking-charges")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Charges Master", description = "Booking charges, and business customers' fuel, FOV, CFT and COD slabs")
public class BookingChargeController {

    private final BookingChargeService service;
    private final ChargeSheetService sheets;

    public record QuoteRequest(UUID customerId, UUID serviceTypeId, UUID packageTypeId, BigDecimal freight, BigDecimal chargeableWeight,
                               Integer pieces, BigDecimal codAmount,
                               /** Booked as a Reverse Shipment: its reverse pick up and packing charges apply. */
                               Boolean returnPickup,
                               /** What a % of the value (Insurance) is taken on; omitted = 0, so only its minimum applies. */
                               BigDecimal shipmentValue) {
    }

    @GetMapping
    @Operation(summary = "The company's charges", description = "All eight, in order; a charge never set is inactive "
            + "(COD defaults to 2% of the COD amount, minimum 100).")
    public ApiResponse<List<Rate>> company() {
        return ApiResponse.success(service.companyRates());
    }

    @PutMapping("/{code}")
    @Operation(summary = "Set a company charge", description = "COMPANY_ADMIN. `calc`: FIXED, PER_KG, PER_PIECE, "
            + "PERCENT_OF_FREIGHT (PERCENT_OF_COD for COD only); `minAmount` optional. Insurance may be PERCENT_OF_VALUE: `value` % of the shipment value "
            + "up to `valueLimit`, `percentAbove` % on the rest.")
    public ApiResponse<Rate> saveCompany(@PathVariable BookingChargeCode code, @RequestBody RateInput input) {
        return ApiResponse.success(service.saveCompanyRate(code, input), "Charge saved");
    }

    @GetMapping("/customers")
    @Operation(summary = "Every business customer's own charges", description = "COMPANY_ADMIN. One row per active business "
            + "customer for All Modes (`serviceTypeId` null) and one per service type / package type they have something of their own for. "
            + "A null setting or a missing charge is not set there: what applies without it applies. "
            + "`customerId`: only that customer's rows.")
    public ApiResponse<List<ChargeRow>> customerRows(@RequestParam(required = false) UUID customerId) {
        return ApiResponse.success(customerId == null ? service.customerChargeRows() : service.customerChargeRows(customerId));
    }

    public record SheetRequest(List<List<String>> rows, List<String> notes) {
    }

    @PostMapping("/sheet")
    @Operation(summary = "The charge sheet on screen as an Excel file", description = "COMPANY_ADMIN. `rows`: cell text, top to "
            + "bottom; the first three are the headings. `notes` go on a second sheet.")
    public ResponseEntity<byte[]> writeSheet(@RequestBody SheetRequest r) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("customer-charges.xlsx").build().toString())
                .body(sheets.write(r.rows(), r.notes()));
    }

    @PostMapping(value = "/sheet/read", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "The cell text of a filled-in charge sheet", description = "COMPANY_ADMIN. Reads the first sheet; saves "
            + "nothing. The screen shows the changes and saves them row by row.")
    public ApiResponse<List<List<String>>> readSheet(@RequestParam("file") MultipartFile file) throws IOException {
        return ApiResponse.success(sheets.read(file.getInputStream()));
    }

    @PutMapping("/customers/{customerId}/row")
    @Operation(summary = "Save one customer's row", description = "COMPANY_ADMIN. All or nothing. `settings` omitted = "
            + "unchanged, else it replaces this scope's settings. `charges`: only the changed ones by code; null removes one.")
    public ApiResponse<ChargeRow> saveCustomerRow(@PathVariable UUID customerId, @RequestParam(required = false) UUID serviceTypeId,
            @RequestParam(required = false) UUID packageTypeId,
                                                  @RequestBody ChargeRowInput input) {
        return ApiResponse.success(service.saveCustomerChargeRow(customerId, serviceTypeId, packageTypeId, input), "Customer charges saved");
    }

    /** {@code replace} false: a customer with charges of their own stops the copy. */
    public record CopyRequest(List<UUID> toCustomerIds, boolean replace) {
    }

    @PostMapping("/customers/{customerId}/copy")
    @Operation(summary = "Copy a customer's charges to other customers", description = "COMPANY_ADMIN. All or nothing. Every "
            + "charge and automatic setting, for every service type and package type. With `replace`, what the other customers "
            + "had goes; without it, a customer that has charges of their own is refused. Later changes are not shared.")
    public ApiResponse<Integer> copyCustomer(@PathVariable UUID customerId, @RequestBody CopyRequest r) {
        int copied = service.copyCustomerCharges(customerId, r.toCustomerIds(), r.replace());
        return ApiResponse.success(copied, "Charges copied");
    }

    @GetMapping("/customers/{customerId}")
    @Operation(summary = "A business customer's charges", description = "Each charge with what applies without an override "
            + "here and the customer's override. `serviceTypeId` omitted = All Modes; given = that service type's overrides "
            + "(what applies without one is the customer's less specific override, else the company's). "
            + "`packageTypeId` omitted = every package type; given = that package type's overrides.")
    public ApiResponse<List<CustomerRate>> customer(@PathVariable UUID customerId,
                                                    @RequestParam(required = false) UUID serviceTypeId,
            @RequestParam(required = false) UUID packageTypeId) {
        return ApiResponse.success(service.customerRates(customerId, serviceTypeId, packageTypeId));
    }

    @PutMapping("/customers/{customerId}/{code}")
    @Operation(summary = "Override a charge for a business customer", description = "COMPANY_ADMIN. `serviceTypeId` omitted = All Modes.")
    public ApiResponse<Rate> saveCustomer(@PathVariable UUID customerId, @PathVariable BookingChargeCode code,
                                          @RequestParam(required = false) UUID serviceTypeId,
            @RequestParam(required = false) UUID packageTypeId, @RequestBody RateInput input) {
        return ApiResponse.success(service.saveCustomerRate(customerId, serviceTypeId, packageTypeId, code, input), "Customer charge saved");
    }

    @DeleteMapping("/customers/{customerId}/{code}")
    @Operation(summary = "Reset a customer's override", description = "COMPANY_ADMIN. What applies without it applies again.")
    public ApiResponse<Void> resetCustomer(@PathVariable UUID customerId, @PathVariable BookingChargeCode code,
                                           @RequestParam(required = false) UUID serviceTypeId,
            @RequestParam(required = false) UUID packageTypeId) {
        service.resetCustomerRate(customerId, serviceTypeId, packageTypeId, code);
        return ApiResponse.success(null, "Customer charge reset");
    }

    @GetMapping("/customers/{customerId}/settings")
    @Operation(summary = "A customer's automatic settings", description = "Fuel surcharge, FOV, CFT and COD slabs of this "
            + "scope's own row (`serviceTypeId` omitted = All Modes), and the effective ones a booking uses.")
    public ApiResponse<SettingsView> settings(@PathVariable UUID customerId, @RequestParam(required = false) UUID serviceTypeId,
            @RequestParam(required = false) UUID packageTypeId) {
        return ApiResponse.success(new SettingsView(service.customerSettings(customerId, serviceTypeId, packageTypeId),
                service.effectiveSettings(customerId, serviceTypeId, packageTypeId)));
    }

    public record SettingsView(Settings own, Settings effective) {
    }

    @PutMapping("/customers/{customerId}/settings")
    @Operation(summary = "Set a customer's automatic settings", description = "COMPANY_ADMIN. Replaces this scope's row; "
            + "a null field is not set here. `fuelOn` FREIGHT or TOTAL (default TOTAL: freight + every other charge, before GST). "
            + "FOV: `fovPercent` of the value up to `fovValueLimit`, `fovPercentAbove` on the rest, at least `fovMin`. "
            + "CFT: kg = L x W x H (cm) / CFT. `minChargeableWeight`: a parcel is charged on at least this many kg "
            + "(0 on a service type: no minimum there). `codSlabs`: [{from, to, percent}].")
    public ApiResponse<Settings> saveSettings(@PathVariable UUID customerId, @RequestParam(required = false) UUID serviceTypeId,
            @RequestParam(required = false) UUID packageTypeId,
                                              @RequestBody Settings settings) {
        return ApiResponse.success(service.saveCustomerSettings(customerId, serviceTypeId, packageTypeId, settings), "Customer settings saved");
    }

    @DeleteMapping("/customers/{customerId}/settings")
    @Operation(summary = "Reset a customer's automatic settings", description = "COMPANY_ADMIN.")
    public ApiResponse<Void> resetSettings(@PathVariable UUID customerId, @RequestParam(required = false) UUID serviceTypeId,
            @RequestParam(required = false) UUID packageTypeId) {
        service.resetCustomerSettings(customerId, serviceTypeId, packageTypeId);
        return ApiResponse.success(null, "Customer settings reset");
    }

    @PostMapping("/quote")
    @Operation(summary = "Charges for a booking", description = "Every active charge with its amount for this freight, "
            + "chargeable weight, pieces and COD amount (the customer's value for this service type and package type where overridden), "
            + "and the customer's effective automatic settings, for the booking screen.")
    public ApiResponse<Quote> quote(@RequestBody QuoteRequest r) {
        return ApiResponse.success(service.quote(r.customerId(), r.serviceTypeId(), r.packageTypeId(), r.freight(), r.chargeableWeight(),
                r.pieces() == null ? 1 : r.pieces(), r.codAmount(), Boolean.TRUE.equals(r.returnPickup()), r.shipmentValue()));
    }

    @GetMapping("/shipments/{shipmentId}")
    @Operation(summary = "A booking's picked charges")
    public ApiResponse<List<Line>> shipment(@PathVariable UUID shipmentId) {
        return ApiResponse.success(service.linesFor(shipmentId));
    }
}
