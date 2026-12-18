package com.courier.modules.tariff.api;

import com.courier.modules.tariff.application.CustomerTariffWorkbookService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/** Business customers' rate cards as Excel: the Upload Rates template, and an export of the rates with their details. */
@RestController
@RequestMapping("/api/v1/customer-tariff")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Customer Tariff", description = "A business customer's own rate card from their old-software rate sheet")
public class CustomerTariffWorkbookController {

    private static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final CustomerTariffWorkbookService service;

    @GetMapping("/template")
    @Operation(summary = "Upload Rates template (.xlsx)",
            description = "The upload's columns with example rows, how to fill them, and the company's zones, modes, products and rate types.")
    public ResponseEntity<byte[]> template() {
        return file(service.template(), "customer-rates-upload-template.xlsx");
    }

    @GetMapping("/export")
    @Operation(summary = "Export customer rates (.xlsx)",
            description = "customerId: one customer, else every customer's cards. Sheet Rates is in the upload layout (can be "
                    + "uploaded again); Rate Cards and Charges give each card's details.")
    public ResponseEntity<byte[]> export(@RequestParam(required = false) UUID customerId) {
        return file(service.export(customerId), "customer-rates-" + LocalDate.now() + ".xlsx");
    }

    private static ResponseEntity<byte[]> file(byte[] body, String name) {
        return ResponseEntity.ok().contentType(XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .body(body);
    }
}
