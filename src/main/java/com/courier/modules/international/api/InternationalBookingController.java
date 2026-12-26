package com.courier.modules.international.api;

import com.courier.modules.international.application.InternationalBookingService;
import com.courier.modules.international.application.InternationalBookingService.BookCommand;
import com.courier.modules.international.application.InternationalBookingService.CourierCommand;
import com.courier.modules.international.application.InternationalBookingService.Booked;
import com.courier.modules.international.application.InternationalBookingService.Box;
import com.courier.modules.international.domain.IntlCourier;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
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
        static PackageResponse of(Box p) {
            return new PackageResponse(p.lineNo(), p.boxes(), p.weightPerBox(), p.actualWeight(),
                    p.lengthCm(), p.widthCm(), p.heightCm(), p.chargeableWeight());
        }
    }

    /**
     * An international booking, as before V261 (the web's international screens read this shape). {@code id} is the
     * shipment's id, so the shipment page, tracking, out-scan and DRS find the same row.
     */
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
                                   String shipmentStatus, String cancelReason, Instant createdAt, UUID createdBy,
                                   List<PackageResponse> packages, BigDecimal declaredValue, Long version,
                                   String invoiceNumber) {
        static ShipmentResponse of(Booked b) {
            Shipment s = b.shipment();
            ShipmentCharge c = b.charge();
            BigDecimal freight = c == null ? zero() : nz(c.getFreight());
            BigDecimal destination = c == null ? zero() : nz(c.getIntlDestinationCharge());
            BigDecimal ess = c == null ? zero() : nz(c.getIntlEssCharge());
            BigDecimal transport = c == null ? zero() : nz(c.getIntlTransportCharge());
            BigDecimal clearance = c == null ? zero() : nz(c.getIntlClearanceCharge());
            BigDecimal other = c == null ? zero() : nz(c.getIntlOtherCharge());
            BigDecimal total = freight.add(destination).add(ess).add(transport).add(clearance).add(other);
            BigDecimal fuel = c == null ? zero() : nz(c.getFuelCharge());
            String consigneeCity = s.getToCity();
            String countryName = s.getDestinationCountryName();
            if (consigneeCity != null && countryName != null) {
                consigneeCity = consigneeCity.equals(countryName) ? null
                        : consigneeCity.endsWith(", " + countryName)
                        ? consigneeCity.substring(0, consigneeCity.length() - countryName.length() - 2) : consigneeCity;
            }
            boolean cancelled = s.getStatus() == ShipmentStatus.CANCELLED;
            return new ShipmentResponse(s.getId(), s.getBookingBranchId(), s.getBookingDate(), s.getIntlDirection(),
                    s.getIntlBillType(), s.getShipmentType() == null ? null : s.getShipmentType().name(),
                    s.getIntlCourierId(), s.getIntlCourierName(), s.getIntlForwarder(),
                    s.getShipmentNumber(), s.getForwarderNumber(), s.getRemarks(), s.getBusinessCustomerId(),
                    s.getSenderName(), s.getSenderContact(), s.getSenderAddress(),
                    InternationalBookingService.NO_PINCODE.equals(s.getPickupPincode()) ? null : s.getPickupPincode(),
                    s.getSenderState(), s.getFromCity(), s.getKycType(), s.getKycNumber(),
                    s.getReceiverName(), s.getReceiverCompany(), s.getReceiverAddress(), consigneeCity,
                    s.getReceiverZipcode(), s.getDestinationCountryCode(), countryName,
                    s.getReceiverContact(), s.getReceiverEmail(),
                    s.getNumberOfPackages() == null ? 0 : s.getNumberOfPackages(), s.getActualWeight(),
                    s.getChargeableWeight(), freight, destination, ess, transport, clearance, other, total,
                    c == null ? zero() : nz(c.getIntlFuelPercent()), fuel, total.add(fuel),
                    c == null ? zero() : nz(c.getIntlCgstAmount()), c == null ? zero() : nz(c.getIntlSgstAmount()),
                    c == null ? zero() : nz(c.getIntlIgstAmount()), c == null ? zero() : nz(c.getNetAmount()),
                    s.getIntlPayBy(), s.getIntlRefNo(), cancelled ? "CANCELLED" : "BOOKED", s.getStatus().name(),
                    null, s.getCreatedAt(), s.getCreatedBy(),
                    b.boxes() == null ? null : b.boxes().stream().map(PackageResponse::of).toList(),
                    s.getDeclaredValue(), s.getVersion(), b.invoiceNumber());
        }

        private static BigDecimal zero() {
            return BigDecimal.ZERO.setScale(2);
        }

        private static BigDecimal nz(BigDecimal v) {
            return v == null ? zero() : v.setScale(2, java.math.RoundingMode.HALF_UP);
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
    public ResponseEntity<ApiResponse<ShipmentResponse>> book(@Valid @RequestBody BookCommand request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(ShipmentResponse.of(service.book(request)), "Shipment booked"));
    }

    @GetMapping("/shipments")
    @Operation(summary = "International bookings of a period",
            description = "Default the last 30 days, at most a year. A company admin or finance user sees every branch "
                    + "unless `branchId` is given; anyone else sees their own branch. `q` (any date, partial, any case) matches the "
                    + "shipment / AWB, tracking or forward number, consigner, consignee or company, or the destination country.")
    public ApiResponse<List<ShipmentResponse>> list(
            @RequestParam(required = false) UUID branchId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String q) {
        return ApiResponse.success(service.search(branchId, from, to, q).stream().map(ShipmentResponse::of).toList());
    }

    @GetMapping("/shipments/{id}")
    @Operation(summary = "One international booking with its box rows")
    public ApiResponse<ShipmentResponse> get(@PathVariable UUID id) {
        return ApiResponse.success(ShipmentResponse.of(service.get(id)));
    }

    @PutMapping("/shipments/{id}")
    @Operation(summary = "Correct an international booking",
            description = "Company admin, branch manager or booking operator (own branch), only while it is BOOKED. Send the whole "
                    + "booking as for a new one. The airway number and the branch cannot change; the same courier keeps the "
                    + "booked fuel %. `version` is the one the form was opened with: 409 when someone saved it since.")
    public ApiResponse<ShipmentResponse> update(@PathVariable UUID id, @RequestParam(required = false) Long version,
                                                @Valid @RequestBody BookCommand request) {
        return ApiResponse.success(ShipmentResponse.of(service.update(id, version, request)), "Shipment saved");
    }

    @PostMapping("/shipments/{id}/cancel")
    @Operation(summary = "Cancel an international booking", description = "A reason is required. A cancelled cash booking "
            + "leaves the booking user's petty cash.")
    public ApiResponse<ShipmentResponse> cancel(@PathVariable UUID id, @RequestBody(required = false) CancelRequest request) {
        return ApiResponse.success(ShipmentResponse.of(service.cancel(id, request == null ? null : request.reason())),
                "Booking cancelled");
    }
}
