package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.ShipmentBoxService;
import com.courier.modules.shipment.domain.ShipmentBox;
import com.courier.modules.shipment.domain.WeighSource;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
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

    public record BoxResponse(UUID id, UUID shipmentId, int boxNo, String label, BigDecimal actualKg, BigDecimal lengthCm,
                              BigDecimal widthCm, BigDecimal heightCm, Instant weighedAt, WeighSource weighSource,
                              boolean hasPhoto) {
        static BoxResponse of(ShipmentBox b) {
            return new BoxResponse(b.getId(), b.getShipmentId(), b.getBoxNo(), b.getLabel(), b.getActualKg(), b.getLengthCm(),
                    b.getWidthCm(), b.getHeightCm(), b.getWeighedAt(), b.getWeighSource(), b.getWeighPhotoUrl() != null);
        }
    }

    public record PhotoLink(String url) {
    }

    @GetMapping("/api/v1/shipments/{id}/boxes")
    @Operation(summary = "List a shipment's boxes", description = "One per package, labelled <shipment no>-NNN as printed. "
            + "Made on first use and kept in step with the package count. Weight and size are empty until weighed.")
    public ApiResponse<List<BoxResponse>> list(@PathVariable UUID id) {
        return ApiResponse.success(service.list(id).stream().map(BoxResponse::of).toList());
    }

    @GetMapping("/api/v1/shipment-boxes/by-label")
    @Operation(summary = "Find a box by its scanned label", description = "A bare shipment number finds its only box.")
    public ApiResponse<BoxResponse> byLabel(@RequestParam String label) {
        return ApiResponse.success(BoxResponse.of(service.findByLabel(label)));
    }

    @PostMapping(value = "/api/v1/shipment-boxes/{boxId}/weight", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Weigh a box", description = "Weight in kg and, optionally, all three sizes in cm. A weight typed in "
            + "by hand (source MANUAL, the default) needs a photo of the reading (JPEG or PNG, 5 MB); a SCALE reading none.")
    public ApiResponse<BoxResponse> weigh(@PathVariable UUID boxId, @RequestParam BigDecimal kg,
                                          @RequestParam(required = false) BigDecimal lengthCm,
                                          @RequestParam(required = false) BigDecimal widthCm,
                                          @RequestParam(required = false) BigDecimal heightCm,
                                          @RequestParam(required = false) WeighSource source,
                                          @RequestPart(name = "photo", required = false) MultipartFile photo) throws IOException {
        return ApiResponse.success(BoxResponse.of(service.weigh(boxId, kg, lengthCm, widthCm, heightCm, source,
                photo == null ? null : photo.getBytes())), "Box weighed");
    }

    @GetMapping("/api/v1/shipment-boxes/{boxId}/weight-photo")
    @Operation(summary = "Link to the photo of a typed-in weight (10 minutes)")
    public ApiResponse<PhotoLink> weighPhoto(@PathVariable UUID boxId) {
        return ApiResponse.success(new PhotoLink(service.weighPhotoLink(boxId)));
    }
}
