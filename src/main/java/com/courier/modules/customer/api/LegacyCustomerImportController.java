package com.courier.modules.customer.api;

import com.courier.modules.customer.application.legacy.LegacyCustomerImportService;
import com.courier.modules.customer.application.legacy.LegacyCustomerImportService.Choices;
import com.courier.modules.customer.application.legacy.LegacyCustomerImportService.Report;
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
import java.io.InputStream;
import java.util.Map;
import java.util.UUID;

/** Import old business customers: the old software's customer master and Fuel Master charges (COMPANY_ADMIN). */
@RestController
@RequestMapping("/api/v1/legacy-customers/import")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Customers", description = "Customer management")
public class LegacyCustomerImportController {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final LegacyCustomerImportService service;

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Check the old customer master (and Fuel Master) row by row (saves nothing)",
            description = "customers: the customer master .xlsx (optional: without it, the Fuel Master charges go to business customers already here); charges: the Fuel Master .xlsx. customerChoices: "
                    + "optional JSON {\"old charges customer name\": \"customer code\"}; modeChoices: {\"old mode\": \"service type id\"}.")
    public ApiResponse<Report> preview(@RequestParam(value = "customers", required = false) MultipartFile customers,
                                       @RequestParam(value = "charges", required = false) MultipartFile charges,
                                       @RequestParam(value = "customerChoices", required = false) String customerChoices,
                                       @RequestParam(value = "modeChoices", required = false) String modeChoices) throws IOException {
        return ApiResponse.success(service.preview(stream(customers), stream(charges),
                choices(customerChoices, modeChoices)));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Import: add new customers, fill existing ones, set their charges",
            description = "Rows with errors and skipped rows are left out and listed. Running it again adds nothing twice.")
    public ApiResponse<Report> apply(@RequestParam(value = "customers", required = false) MultipartFile customers,
                                     @RequestParam(value = "charges", required = false) MultipartFile charges,
                                     @RequestParam(value = "customerChoices", required = false) String customerChoices,
                                     @RequestParam(value = "modeChoices", required = false) String modeChoices) throws IOException {
        Report r = service.apply(stream(customers), stream(charges), choices(customerChoices, modeChoices));
        return ApiResponse.success(r, "%d added, %d updated, charges for %d".formatted(r.create(), r.update(), r.chargesApplied()));
    }

    private static InputStream stream(MultipartFile f) throws IOException {
        return f == null || f.isEmpty() ? null : f.getInputStream();
    }

    private static Choices choices(String customers, String modes) {
        try {
            Map<String, String> c = customers == null || customers.isBlank() ? Map.of()
                    : JSON.readValue(customers, new TypeReference<Map<String, String>>() { });
            Map<String, UUID> m = modes == null || modes.isBlank() ? Map.of()
                    : JSON.readValue(modes, new TypeReference<Map<String, UUID>>() { });
            return new Choices(c, m);
        } catch (IOException e) {
            throw new BusinessRuleException("customerChoices must be {\"name\": \"code\"} and modeChoices {\"mode\": \"service type id\"}.");
        }
    }
}
