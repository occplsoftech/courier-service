package com.courier.modules.partnerapi.api;

import com.courier.modules.partnerapi.application.PartnerApiService;
import com.courier.modules.partnerapi.application.PartnerCaller;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * The partner API: a business customer's own system books shipments and gets the AWB at once, reads its rates and
 * serviceable pincodes, tracks, cancels and prints labels. Every call is signed (see PartnerAuthFilter): headers
 * X-Access-Key, X-Timestamp (Unix seconds) and X-Signature = hex HMAC-SHA256(secret, timestamp \n METHOD \n path \n body).
 */
@RestController
@RequestMapping("/api/partner/v1")
@RequiredArgsConstructor
@Tag(name = "Partner API", description = "Book, rate, track: for a business customer's own system. Signed with an access key and secret.")
public class PartnerApiController {

    private final PartnerApiService service;

    public record Bulk(List<PartnerApiService.BookRequest> shipments) {
    }

    public record Cancel(String reason) {
    }

    @GetMapping("/ping")
    @Operation(summary = "Check your signing", description = "Answers who you are when the signature is right.")
    public ApiResponse<Map<String, String>> ping() {
        PartnerCaller c = PartnerCaller.require();
        return ApiResponse.success(Map.of("key", c.keyName(), "time", java.time.Instant.now().toString()), "Signature OK");
    }

    @GetMapping("/serviceability")
    @Operation(summary = "Is a pincode serviceable for you", description = "With each service's delivery time and ODA.")
    public ApiResponse<PartnerApiService.Serviceability> serviceability(@RequestParam String pincode) {
        return ApiResponse.success(service.serviceability(pincode));
    }

    @GetMapping("/pincodes")
    @Operation(summary = "Your serviceable pincodes", description = "Paged by pincode: page from 0, size up to 2000 (500 by default).")
    public ApiResponse<PartnerApiService.PincodePage> pincodes(@RequestParam(defaultValue = "0") int page,
                                                               @RequestParam(defaultValue = "500") int size) {
        return ApiResponse.success(service.pincodes(page, size));
    }

    @GetMapping("/rates/cards")
    @Operation(summary = "Your rate cards", description = "Zone to zone: each lane's weight slabs, and the charges (fuel and others).")
    public ApiResponse<List<PartnerApiService.RateCard>> rateCards() {
        return ApiResponse.success(service.rateCards());
    }

    @PostMapping("/rates/quote")
    @Operation(summary = "Price a shipment", description = "Exactly what booking it would cost; nothing is booked.")
    public ApiResponse<PartnerApiService.Charges> quote(@RequestBody(required = false) PartnerApiService.QuoteRequest body) {
        return ApiResponse.success(service.quote(body));
    }

    @PostMapping("/shipments")
    @Operation(summary = "Book a shipment and get the AWB",
            description = "Credit booking at your rates. The same orderNumber again returns the shipment it booked (200, created=false).")
    public ResponseEntity<ApiResponse<PartnerApiService.Booked>> book(@RequestBody(required = false) PartnerApiService.BookRequest body) {
        PartnerApiService.Booked b = service.book(body);
        return ResponseEntity.status(b.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.success(b, b.created() ? "Booked" : "Already booked"));
    }

    @PostMapping("/shipments/bulk")
    @Operation(summary = "Book up to 100 shipments", description = "Each row is booked on its own; a row that fails does not stop the others.")
    public ApiResponse<List<PartnerApiService.BulkRow>> bookBulk(@RequestBody(required = false) Bulk body) {
        return ApiResponse.success(service.bookBulk(body == null ? null : body.shipments()));
    }

    @GetMapping("/shipments/{awb}")
    @Operation(summary = "Track a shipment", description = "Current status, every step, charges, and the POD once delivered.")
    public ApiResponse<PartnerApiService.ShipmentView> shipment(@PathVariable String awb) {
        return ApiResponse.success(service.shipment(awb));
    }

    @GetMapping("/shipments")
    @Operation(summary = "Find a shipment by your order number")
    public ApiResponse<PartnerApiService.ShipmentView> byOrder(@RequestParam String orderNumber) {
        return ApiResponse.success(service.byOrder(orderNumber));
    }

    @PostMapping("/shipments/{awb}/cancel")
    @Operation(summary = "Cancel a shipment", description = "Only before it leaves the pickup hub.")
    public ApiResponse<PartnerApiService.ShipmentView> cancel(@PathVariable String awb, @RequestBody(required = false) Cancel body) {
        return ApiResponse.success(service.cancel(awb, body == null ? null : body.reason()), "Cancelled");
    }

    @GetMapping("/shipments/{awb}/pod")
    @Operation(summary = "Proof of delivery", description = "Receiver, time, and the POD files as links valid for 7 days.")
    public ApiResponse<PartnerApiService.Pod> pod(@PathVariable String awb) {
        return ApiResponse.success(service.pod(awb));
    }

    @GetMapping(value = "/shipments/{awb}/label", produces = MediaType.APPLICATION_PDF_VALUE)
    @Operation(summary = "Shipping label (PDF, 4 x 6 inch)")
    public ResponseEntity<byte[]> label(@PathVariable String awb) {
        byte[] pdf = service.label(awb);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + awb.replaceAll("[^A-Za-z0-9-]", "") + ".pdf\"")
                .body(pdf);
    }
}
