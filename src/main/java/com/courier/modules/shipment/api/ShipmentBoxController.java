package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.ShipmentBoxService;
import com.courier.modules.shipment.domain.ShipmentBox;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Shipment Boxes", description = "The labelled boxes of a shipment")
public class ShipmentBoxController {

    private final ShipmentBoxService service;

    public record BoxResponse(UUID id, int boxNo, String label, BigDecimal actualKg, BigDecimal lengthCm,
                              BigDecimal widthCm, BigDecimal heightCm, Instant weighedAt) {
        static BoxResponse of(ShipmentBox b) {
            return new BoxResponse(b.getId(), b.getBoxNo(), b.getLabel(), b.getActualKg(), b.getLengthCm(),
                    b.getWidthCm(), b.getHeightCm(), b.getWeighedAt());
        }
    }

    @GetMapping("/api/v1/shipments/{id}/boxes")
    @Operation(summary = "List a shipment's boxes", description = "One per package, labelled <shipment no>-NNN as printed. "
            + "Made on first use and kept in step with the package count. Weight and size are empty until weighed.")
    public ApiResponse<List<BoxResponse>> list(@PathVariable UUID id) {
        return ApiResponse.success(service.list(id).stream().map(BoxResponse::of).toList());
    }
}
