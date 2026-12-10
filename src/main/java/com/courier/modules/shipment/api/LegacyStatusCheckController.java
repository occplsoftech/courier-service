package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.legacy.LegacyStatusCheckService;
import com.courier.modules.shipment.application.legacy.LegacyStatusCheckService.StatusReport;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/** Old Software Status Check: the old software's export compared with our shipments (company admins). */
@RestController
@RequestMapping("/api/v1/legacy-shipments/status-check")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Shipments", description = "Shipment booking")
public class LegacyStatusCheckController {

    private final LegacyStatusCheckService service;

    @GetMapping("/template")
    @Operation(summary = "A sample sheet with the columns Order ID and Status, and the status words understood")
    public ResponseEntity<byte[]> template() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"old-status-check-sample.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(service.template());
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Compare an old-software sheet with our shipments (saves nothing)",
            description = "Needs the columns Order ID and Status. Each row is CHANGED, SAME, REVIEW, NOT_FOUND or ERROR.")
    public ApiResponse<StatusReport> preview(@RequestParam("file") MultipartFile file) throws IOException {
        return ApiResponse.success(service.preview(file.getInputStream()));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Move on the shipments the old software is ahead of",
            description = "Only the CHANGED rows are saved. No shipment is added, no money moves and no customer message is sent.")
    public ApiResponse<StatusReport> apply(@RequestParam("file") MultipartFile file) throws IOException {
        StatusReport r = service.apply(file.getInputStream());
        return ApiResponse.success(r, "%d status(es) changed".formatted(r.changed()));
    }
}
