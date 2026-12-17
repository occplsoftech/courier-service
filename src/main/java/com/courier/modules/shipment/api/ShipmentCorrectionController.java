package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.ShipmentCorrectionService;
import com.courier.modules.shipment.application.ShipmentCorrectionService.Change;
import com.courier.modules.shipment.application.ShipmentCorrectionService.Lookup;
import com.courier.modules.shipment.application.ShipmentCorrectionService.Outcome;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Bulk Shipment Correction: paste shipment numbers, correct their step dates and status (company admin). */
@RestController
@RequestMapping("/api/v1/shipment-corrections")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Shipments", description = "Shipment booking")
public class ShipmentCorrectionController {

    private final ShipmentCorrectionService service;

    public record LookupRequest(@NotEmpty @Size(max = ShipmentCorrectionService.MAX_ROWS) List<String> numbers) {
    }

    public record SaveRequest(@NotBlank @Size(max = 300) String reason,
                              @NotEmpty @Size(max = ShipmentCorrectionService.MAX_ROWS) List<Change> rows) {
    }

    @PostMapping("/lookup")
    @Operation(summary = "Find pasted shipment (or tracking) numbers with their status and step dates",
            description = "Dates: DISPATCHED (outscan), IN_SCAN, OUT_FOR_DELIVERY, DELIVERED; null when the step never happened. "
                    + "Numbers that match no shipment are listed in notFound.")
    public ApiResponse<Lookup> lookup(@Valid @RequestBody LookupRequest request) {
        return ApiResponse.success(service.lookup(request.numbers()));
    }

    @PostMapping
    @Operation(summary = "Save corrected status, booked date and step dates",
            description = "Each row is saved on its own and answers ok or the reason it was refused. A re-dated step is a new "
                    + "timeline entry; the one it replaces is kept but hidden. A status change follows Manual Status Override.")
    public ApiResponse<List<Outcome>> save(@Valid @RequestBody SaveRequest request) {
        List<Outcome> out = service.save(request.rows(), request.reason());
        long ok = out.stream().filter(Outcome::ok).count();
        return ApiResponse.success(out, "%d of %d saved".formatted(ok, out.size()));
    }
}
