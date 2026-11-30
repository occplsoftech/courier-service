package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.bulk.BulkBookingService;
import com.courier.modules.shipment.application.bulk.BulkBookingService.Booked;
import com.courier.modules.shipment.application.bulk.BulkBookingService.Preview;
import com.courier.modules.shipment.application.bulk.BulkBookingService.RowCheck;
import com.courier.modules.shipment.application.bulk.BulkBookingService.RowInput;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** OCCPL bulk booking: many counter bookings (credit or cash) from one Excel sheet. */
@RestController
@RequestMapping("/api/v1/shipments/bulk-booking")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Shipments", description = "Shipment booking")
public class BulkBookingController {

    private final BulkBookingService service;

    public record CheckRowRequest(@NotNull UUID branchId, UUID customerId, int row, Map<String, String> fields) {
    }

    public record BookRequest(@NotNull UUID branchId, UUID customerId, List<RowInput> rows) {
    }

    @GetMapping("/template")
    @Operation(summary = "The bulk booking Excel template")
    public ResponseEntity<byte[]> template() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"bulk-booking-template.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(service.template());
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Check and price every row of a filled sheet (books nothing)",
            description = "customerId: a business customer every row is billed to; none = cash, or each row's Customer Code.")
    public ApiResponse<Preview> preview(@RequestParam("file") MultipartFile file, @RequestParam("branchId") UUID branchId,
                                       @RequestParam(value = "customerId", required = false) UUID customerId) throws IOException {
        return ApiResponse.success(service.preview(file.getInputStream(), branchId, customerId));
    }

    @PostMapping("/row")
    @Operation(summary = "Check and price one row edited on screen (books nothing)")
    public ApiResponse<RowCheck> row(@RequestBody @jakarta.validation.Valid CheckRowRequest request) {
        return ApiResponse.success(service.checkRow(request.branchId(), request.customerId(), request.row(), request.fields()));
    }

    @PostMapping("/book")
    @Operation(summary = "Book the picked rows, each on its own; a row that fails does not stop the others")
    public ApiResponse<List<Booked>> book(@RequestBody @jakarta.validation.Valid BookRequest request) {
        List<Booked> out = service.book(request.branchId(), request.customerId(), request.rows());
        long ok = out.stream().filter(Booked::booked).count();
        return ApiResponse.success(out, "%d of %d shipments booked".formatted(ok, out.size()));
    }
}
