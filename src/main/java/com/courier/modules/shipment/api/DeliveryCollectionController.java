package com.courier.modules.shipment.api;

import com.courier.modules.company.application.CompanySettingsService;
import com.courier.modules.shipment.api.dto.DeliveryCollectionResponse;
import com.courier.modules.shipment.application.DeliveryCollectionService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/shipment-movement")
@RequiredArgsConstructor
@Tag(name = "Delivery collection", description = "What a delivery person collects at the door: cash or online (Razorpay UPI QR)")
@SecurityRequirement(name = "bearerAuth")
public class DeliveryCollectionController {

    private final DeliveryCollectionService service;
    private final CompanySettingsService companySettingsService;

    private DeliveryCollectionResponse respond(UUID shipmentId) {
        return DeliveryCollectionResponse.of(service.view(shipmentId), companySettingsService.get().isPodPhotoRequired());
    }

    @GetMapping("/collections/paid-not-delivered")
    @Operation(summary = "Online payments whose parcel was not delivered (own branch; company admin sees all)")
    public ResponseEntity<ApiResponse<List<DeliveryCollectionService.PaidNotDelivered>>> paidNotDelivered() {
        return ResponseEntity.ok(ApiResponse.success(service.paidNotDelivered()));
    }

    @GetMapping("/{shipmentId}/collection")
    @Operation(summary = "What to collect at delivery, whether Online is on offer, how the customer paid so far, "
            + "and whether the POD photo is required before Delivered")
    public ResponseEntity<ApiResponse<DeliveryCollectionResponse>> get(@PathVariable UUID shipmentId) {
        return ResponseEntity.ok(ApiResponse.success(respond(shipmentId)));
    }

    @PostMapping("/{shipmentId}/collection/qr")
    @Operation(summary = "Open (or return the open) single-use Razorpay UPI QR for the amount to collect")
    public ResponseEntity<ApiResponse<DeliveryCollectionResponse>> openQr(@PathVariable UUID shipmentId) {
        service.openQr(shipmentId);
        return ResponseEntity.ok(ApiResponse.success(respond(shipmentId)));
    }

    @GetMapping("/{shipmentId}/collection/status")
    @Operation(summary = "Ask Razorpay whether the customer has paid; reopens the QR if the amount changed")
    public ResponseEntity<ApiResponse<DeliveryCollectionResponse>> status(@PathVariable UUID shipmentId) {
        service.status(shipmentId);
        return ResponseEntity.ok(ApiResponse.success(respond(shipmentId)));
    }
}
