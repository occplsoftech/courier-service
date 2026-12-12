package com.courier.modules.vendorbilling.api;

import com.courier.modules.vendorbilling.application.BillingPartnerImportService;
import com.courier.modules.vendorbilling.application.BillingPartnerImportService.Report;
import com.courier.shared.api.ApiResponse;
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

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/billing-partners/import")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Billing Partners", description = "Vendor and co-loader payees: tax, TDS, bank and credit days")
public class BillingPartnerImportController {

    private final BillingPartnerImportService service;

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Check a partner sheet", description = "Saves nothing. Every row with its action (CREATE, UPDATE, "
            + "ERROR) and all its problems. Columns: Name*, Role* (Vendor, Co-loader, Both), Vendor Branch Code, Co-loader "
            + "Name, Contact Person, Mobile, Email, City, Pickup From Office, Credit Days, GSTIN, Vendor GST Type, Vendor GST "
            + "Rate, Co-loader GST Type, Co-loader GST Rate, PAN, Constitution, TDS Section, TDS Rate, TDS Exempt, TDS "
            + "Exempt Reason, Notes.")
    public ApiResponse<Report> preview(@RequestParam("file") MultipartFile file) throws IOException {
        try (InputStream in = file.getInputStream()) {
            return ApiResponse.success(service.preview(in));
        }
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Import a partner sheet", description = "Saves the valid rows (create, or update the partner of "
            + "the same name) and reports the rest. Missing co-loaders are created. Bank accounts are not imported.")
    public ApiResponse<Report> apply(@RequestParam("file") MultipartFile file) throws IOException {
        try (InputStream in = file.getInputStream()) {
            return ApiResponse.success(service.apply(in));
        }
    }
}
