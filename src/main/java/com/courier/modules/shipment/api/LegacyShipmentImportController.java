package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.legacy.LegacyShipmentImportService;
import com.courier.modules.shipment.application.legacy.LegacyShipmentImportService.Report;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.api.ApiResponse;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.Map;
import java.util.UUID;

/** Import old shipments: the old software's shipment export, brought in as live shipments (company admins). */
@RestController
@RequestMapping("/api/v1/legacy-shipments/import")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Shipments", description = "Shipment booking")
public class LegacyShipmentImportController {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final LegacyShipmentImportService service;

    @GetMapping("/template")
    @Operation(summary = "A blank shipment sheet with every column read, two sample rows and the values understood")
    public ResponseEntity<byte[]> template() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"old-shipments-template.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(service.template());
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Check an old-software shipment sheet row by row (saves nothing)",
            description = "branches: optional JSON {\"old branch name\": \"our branch id\"} for old names that do not match.")
    public ApiResponse<Report> preview(@RequestParam("file") MultipartFile file,
                                       @RequestParam(value = "branches", required = false) String branches) throws IOException {
        return ApiResponse.success(service.preview(file.getInputStream(), choices(branches)));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Import the sheet: add new shipments, move imported ones on",
            description = "Rows with errors are skipped and listed. Uploading the same sheet again adds nothing twice.")
    public ApiResponse<Report> apply(@RequestParam("file") MultipartFile file,
                                     @RequestParam(value = "branches", required = false) String branches) throws IOException {
        Report r = service.apply(file.getInputStream(), choices(branches));
        return ApiResponse.success(r, "%d added, %d updated".formatted(r.create(), r.update()));
    }

    private static Map<String, UUID> choices(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return JSON.readValue(json, new TypeReference<Map<String, UUID>>() { });
        } catch (IOException e) {
            throw new BusinessRuleException("branches must be {\"old branch name\": \"branch id\"}.");
        }
    }
}
