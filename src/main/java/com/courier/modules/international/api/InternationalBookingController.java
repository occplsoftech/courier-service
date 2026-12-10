package com.courier.modules.international.api;

import com.courier.modules.international.application.InternationalBookingService;
import com.courier.modules.international.application.InternationalBookingService.BookCommand;
import com.courier.modules.international.application.InternationalBookingService.CourierCommand;
import com.courier.modules.international.domain.IntlCourier;
import com.courier.modules.international.domain.IntlShipment;
import com.courier.modules.international.domain.IntlShipmentPackage;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/international")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "International Booking", description = "International export / import bookings and the international courier master")
public class InternationalBookingController {

    private final InternationalBookingService service;

    public record CourierResponse(UUID id, String name, String forwarder, BigDecimal fuelSurchargePercent, boolean active) {
        static CourierResponse of(IntlCourier c) {
            return new CourierResponse(c.getId(), c.getName(), c.getForwarder(), c.getFuelSurchargePercent(), c.isActive());
        }
    }

    public record PackageResponse(int lineNo, int boxes, BigDecimal weightPerBox, BigDecimal actualWeight,
                                  BigDecimal lengthCm, BigDecimal widthCm, BigDecimal heightCm, BigDecimal chargeableWeight) {
        static PackageResponse of(IntlShipmentPackage p) {
            return new PackageResponse(p.getLineNo(), p.getBoxes(), p.getWeightPerBox(), p.getActualWeight(),
                    p.getLengthCm(), p.getWidthCm(), p.getHeightCm(), p.getChargeableWeight());
        }
    }

    public record ShipmentResponse(UUID id, UUID branchId, LocalDate bookingDate, String direction, String billType,
                                   String product, UUID courierId, String courierName, String forwarder, String awbNo,
                                   String forwardNo, String description, UUID customerId,
                                   String consignerName, String consignerContact, String consignerAddress,
                                   String consignerPincode, String consignerState, String consignerCity,
                                   String kycType, String kycNumber,
                                   String consigneeName, String consigneeCompany, String consigneeAddress,
                                   String consigneeCity, String consigneeZipcode, String countryCode, String countryName,
                                   String consigneeContact, String consigneeEmail,
                                   int totalBoxes, BigDecimal actualWeight, BigDecimal chargeableWeight,
                                   BigDecimal freight, BigDecimal destination, BigDecimal ess, BigDecimal transport,
                                   BigDecimal clearance, BigDecimal other, BigDecimal total, BigDecimal fuelPercent,
                                   BigDecimal fuelAmount, BigDecimal subTotal, BigDecimal cgst, BigDecimal sgst,
                                   BigDecimal igst, BigDecimal grandTotal, String payBy, String refNo, String status,
                                   String cancelReason, Instant createdAt, UUID createdBy,
                                   List<PackageResponse> packages) {
        static ShipmentResponse of(IntlShipment s, List<IntlShipmentPackage> packages) {
            return new ShipmentResponse(s.getId(), s.getBranchId(), s.getBookingDate(), s.getDirection().name(),
                    s.getBillType().name(), s.getProduct().name(), s.getCourierId(), s.getCourierName(), s.getForwarder(),
                    s.getAwbNo(), s.getForwardNo(), s.getDescription(), s.getCustomerId(),
                    s.getConsignerName(), s.getConsignerContact(), s.getConsignerAddress(), s.getConsignerPincode(),
                    s.getConsignerState(), s.getConsignerCity(), s.getKycType() == null ? null : s.getKycType().name(),
                    s.getKycNumber(), s.getConsigneeName(), s.getConsigneeCompany(), s.getConsigneeAddress(),
                    s.getConsigneeCity(), s.getConsigneeZipcode(), s.getCountryCode(), s.getCountryName(),
                    s.getConsigneeContact(), s.getConsigneeEmail(), s.getTotalBoxes(), s.getActualWeight(),
                    s.getChargeableWeight(), s.getFreightCharge(), s.getDestinationCharge(), s.getEssCharge(),
                    s.getTransportCharge(), s.getClearanceCharge(), s.getOtherCharge(), s.getTotalCharge(),
                    s.getFuelPercent(), s.getFuelAmount(), s.getSubTotal(), s.getCgstAmount(), s.getSgstAmount(),
                    s.getIgstAmount(), s.getGrandTotal(), s.getPayBy().name(), s.getRefNo(), s.getStatus().name(),
                    s.getCancelReason(), s.getCreatedAt(), s.getCreatedBy(),
                    packages == null ? null : packages.stream().map(PackageResponse::of).toList());
        }
    }

    public record CancelRequest(String reason) {
    }

    // ---- courier master

    @GetMapping("/couriers")
    @Operation(summary = "International couriers", description = "`activeOnly=true` for the booking form's list.")
    public ApiResponse<List<CourierResponse>> couriers(@RequestParam(defaultValue = "false") boolean activeOnly) {
        return ApiResponse.success(service.couriers(activeOnly).stream().map(CourierResponse::of).toList());
    }

    @PostMapping("/couriers")
    @Operation(summary = "Add an international courier", description = "Company admin. Name, forwarder and fuel surcharge %.")
    public ResponseEntity<ApiResponse<CourierResponse>> createCourier(@RequestBody CourierCommand request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(CourierResponse.of(service.createCourier(request)), "Courier added"));
    }

    @PutMapping("/couriers/{id}")
    @Operation(summary = "Change an international courier", description = "Company admin. Old bookings keep their fuel %.")
    public ApiResponse<CourierResponse> updateCourier(@PathVariable UUID id, @RequestBody CourierCommand request) {
        return ApiResponse.success(CourierResponse.of(service.updateCourier(id, request)), "Courier saved");
    }

    @DeleteMapping("/couriers/{id}")
    @Operation(summary = "Remove an international courier", description = "Company admin. Old bookings keep its name.")
    public ApiResponse<Void> deleteCourier(@PathVariable UUID id) {
        service.deleteCourier(id);
        return ApiResponse.success("Courier removed");
    }

    // ---- bookings

    @PostMapping("/shipments")
    @Operation(summary = "Book an international shipment",
            description = "Company admin, branch manager or booking operator. The airway number is the shipment number "
                    + "(unique). Charges and GST are typed; total, fuel (courier's %), sub total and grand total are "
                    + "worked out again by the server. A cash bill adds its grand total to the booking user's petty cash.")
    public ResponseEntity<ApiResponse<ShipmentResponse>> book(@RequestBody BookCommand request) {
        var b = service.book(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(ShipmentResponse.of(b.shipment(), b.packages()), "Shipment booked"));
    }

    @GetMapping("/shipments")
    @Operation(summary = "International bookings of a period",
            description = "Default the last 30 days, at most a year. A company admin or finance user sees every branch "
                    + "unless `branchId` is given; anyone else sees their own branch. `q` matches AWB, forward no or a name.")
    public ApiResponse<List<ShipmentResponse>> list(
            @RequestParam(required = false) UUID branchId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String q) {
        return ApiResponse.success(service.search(branchId, from, to, q).stream()
                .map(s -> ShipmentResponse.of(s, null)).toList());
    }

    @GetMapping("/shipments/{id}")
    @Operation(summary = "One international booking with its box rows")
    public ApiResponse<ShipmentResponse> get(@PathVariable UUID id) {
        var b = service.get(id);
        return ApiResponse.success(ShipmentResponse.of(b.shipment(), b.packages()));
    }

    @PostMapping("/shipments/{id}/cancel")
    @Operation(summary = "Cancel an international booking", description = "A reason is required. A cancelled cash booking "
            + "leaves the booking user's petty cash.")
    public ApiResponse<ShipmentResponse> cancel(@PathVariable UUID id, @RequestBody(required = false) CancelRequest request) {
        return ApiResponse.success(ShipmentResponse.of(service.cancel(id, request == null ? null : request.reason()), null),
                "Booking cancelled");
    }
}
