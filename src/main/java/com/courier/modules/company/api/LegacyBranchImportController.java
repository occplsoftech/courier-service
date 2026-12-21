package com.courier.modules.company.api;

import com.courier.modules.company.application.legacy.LegacyBranchImportService;
import com.courier.modules.company.application.legacy.LegacyBranchImportService.Report;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.exception.BusinessRuleException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

/** Import old branches: the old software's branch master (COMPANY_ADMIN). */
@RestController
@RequestMapping("/api/v1/legacy-branches/import")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Branches", description = "Branch management")
public class LegacyBranchImportController {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final LegacyBranchImportService service;

    @org.springframework.web.bind.annotation.GetMapping("/template")
    @Operation(summary = "A blank old branch master to fill: the columns read, an example row and notes")
    public org.springframework.http.ResponseEntity<byte[]> template() {
        return org.springframework.http.ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"old-branches-template.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(service.template());
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Check the old branch master row by row (saves nothing)",
            description = "choices: optional JSON {\"old branch code\": \"our branch id\" | \"NEW\"}.")
    public ApiResponse<Report> preview(@RequestParam("file") MultipartFile file,
                                       @RequestParam(value = "choices", required = false) String choices) throws IOException {
        return ApiResponse.success(service.preview(file.getInputStream(), choices(choices)));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Import: create new branches, give matched ones their old code and fill their empty fields",
            description = "New branches get their branch login (shown once in the result). Running it again adds nothing twice.")
    public ApiResponse<Report> apply(@RequestParam("file") MultipartFile file,
                                     @RequestParam(value = "choices", required = false) String choices) throws IOException {
        Report r = service.apply(file.getInputStream(), choices(choices));
        return ApiResponse.success(r, "%d added, %d updated".formatted(r.create(), r.update()));
    }

    private static Map<String, String> choices(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return JSON.readValue(json, new TypeReference<Map<String, String>>() { });
        } catch (IOException e) {
            throw new BusinessRuleException("choices must be {\"old branch code\": \"branch id or NEW\"}.");
        }
    }
}
