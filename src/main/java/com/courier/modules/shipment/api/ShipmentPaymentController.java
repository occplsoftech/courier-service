package com.courier.modules.shipment.api;

import com.courier.modules.shipment.api.dto.ShipmentCheckoutConfirmRequest;
import com.courier.modules.shipment.api.dto.ShipmentCheckoutResponse;
import com.courier.modules.shipment.api.dto.ShipmentPaymentResponse;
import com.courier.modules.shipment.application.ShipmentPaymentService;
import com.courier.modules.shipment.domain.ShipmentPayment;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Tag(name = "Shipment payments", description = "How the customer pays a Paid booking: Razorpay QR, cash or UPI QR")
@SecurityRequirement(name = "bearerAuth")
public class ShipmentPaymentController {

    private final ShipmentPaymentService service;
    private final com.courier.modules.shipment.application.RazorpayBookingPayments razorpayBookings;

    /** The Razorpay list with its heading filters (POST: the filters do not fit a query string). */
    public record RazorpayListRequest(ShipmentPayment.Status status, java.time.LocalDate from, java.time.LocalDate to, UUID branchId,
                                      String q, java.util.Map<String, com.courier.modules.shipment.application.RazorpayBookingPayments.ColumnFilter> columns,
                                      Integer page, Integer size) {
        com.courier.modules.shipment.application.RazorpayBookingPayments.Filter filter() {
            return new com.courier.modules.shipment.application.RazorpayBookingPayments.Filter(status == null ? null : status.name(),
                    from, to, branchId, q, columns == null ? java.util.Map.of() : columns);
        }
    }

    @PostMapping("/shipment-payments/razorpay/search")
    @Operation(summary = "The Razorpay list, filtered by its headings as in Excel")
    public ResponseEntity<ApiResponse<com.courier.modules.shipment.application.RazorpayBookingPayments.Result>> razorpaySearch(
            @org.springframework.web.bind.annotation.RequestBody RazorpayListRequest body) {
        return ResponseEntity.ok(ApiResponse.success(razorpayBookings.search(body.filter(),
                body.page() == null ? 0 : body.page(), body.size() == null ? 20 : body.size())));
    }

    @PostMapping("/shipment-payments/razorpay/values/{column}")
    @Operation(summary = "A Razorpay list column's values (with counts) for its heading filter; the column's own filter is ignored")
    public ResponseEntity<ApiResponse<com.courier.modules.shipment.application.RazorpayBookingPayments.ColumnValues>> razorpayValues(
            @PathVariable String column, @RequestParam(required = false) String contains,
            @org.springframework.web.bind.annotation.RequestBody RazorpayListRequest body) {
        return ResponseEntity.ok(ApiResponse.success(razorpayBookings.values(body.filter(), column, contains)));
    }

    @GetMapping("/shipment-payments/razorpay")
    @Operation(summary = "Bookings paid or pending on Razorpay, newest first, with where each Razorpay payment stands")
    public ResponseEntity<ApiResponse<com.courier.modules.shipment.application.RazorpayBookingPayments.Result>> razorpay(
            @RequestParam(required = false) ShipmentPayment.Status status,
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate from,
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate to,
            @RequestParam(required = false) UUID branchId, @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(ApiResponse.success(razorpayBookings.search(
                new com.courier.modules.shipment.application.RazorpayBookingPayments.Filter(status == null ? null : status.name(), from, to, branchId, q), page, size)));
    }

    @GetMapping("/shipments/{id}/payment")
    @Operation(summary = "The shipment's payment; a pending Razorpay payment is checked with Razorpay first")
    public ResponseEntity<ApiResponse<ShipmentPaymentResponse>> get(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(service.status(id).map(ShipmentPaymentResponse::of).orElse(null)));
    }

    @PostMapping("/shipments/{id}/payment/qr")
    @Operation(summary = "Razorpay QR for the shipment's final amount (the open one, or a new one once it expired)")
    public ResponseEntity<ApiResponse<ShipmentPaymentResponse>> qr(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(ShipmentPaymentResponse.of(service.openQr(id))));
    }

    @PostMapping("/shipments/{id}/payment/order")
    @Operation(summary = "Razorpay order for Razorpay Checkout (the wallet recharge popup) for the shipment's final amount")
    public ResponseEntity<ApiResponse<ShipmentCheckoutResponse>> order(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(ShipmentCheckoutResponse.of(service.openOrder(id))));
    }

    @PostMapping("/shipments/{id}/payment/confirm")
    @Operation(summary = "Confirm a Razorpay Checkout payment; PAID only once Razorpay reports it captured in full")
    public ResponseEntity<ApiResponse<ShipmentPaymentResponse>> confirm(@PathVariable UUID id,
            @jakarta.validation.Valid @org.springframework.web.bind.annotation.RequestBody ShipmentCheckoutConfirmRequest body) {
        return ResponseEntity.ok(ApiResponse.success(ShipmentPaymentResponse.of(
                service.confirmCheckout(id, body.gatewayOrderId(), body.paymentReference(), body.signature()))));
    }

    @GetMapping("/shipment-payments")
    @Operation(summary = "Payments of Paid bookings, newest first; status=PENDING lists Razorpay payments still due")
    public ResponseEntity<ApiResponse<PageResponse<ShipmentPaymentResponse>>> list(
            @RequestParam(required = false) ShipmentPayment.Status status,
            @RequestParam(required = false) UUID branchId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        var result = service.search(status, branchId, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)))
                .map(ShipmentPaymentResponse::of);
        return ResponseEntity.ok(ApiResponse.success(PageResponse.from(result)));
    }
}
