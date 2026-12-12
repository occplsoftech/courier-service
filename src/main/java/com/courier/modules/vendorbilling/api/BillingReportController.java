package com.courier.modules.vendorbilling.api;

import com.courier.modules.vendorbilling.report.BillingReportService;
import com.courier.modules.vendorbilling.report.BillingReportService.FixedUse;
import com.courier.modules.vendorbilling.report.BillingReportService.MarginReport;
import com.courier.modules.vendorbilling.report.BillingReportService.Scorecard;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/** Phase 7: vendor billing reports. Company admin. At most 92 days at a time. */
@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Vendor Billing Reports", description = "Margin per shipment, lane and customer; partner scorecard; fixed deals")
public class BillingReportController {

    private static final String ADMIN = "hasRole('COMPANY_ADMIN')";

    private final BillingReportService reports;

    @GetMapping("/api/v1/vendor-billing/reports/margins")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Revenue before GST against partner cost for shipments booked in the period")
    public ApiResponse<MarginReport> margins(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(reports.margins(from, to));
    }

    @GetMapping("/api/v1/vendor-billing/reports/scorecard")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Per partner: cost, deliveries and days to deliver, RTO %, damage and disputes in the period")
    public ApiResponse<List<Scorecard>> scorecard(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(reports.scorecard(from, to));
    }

    @GetMapping("/api/v1/vendor-billing/reports/fixed-use")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Monthly fixed charges in the period: LRs, cost per LR and how much of the cap was used")
    public ApiResponse<List<FixedUse>> fixedUse(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(reports.fixedUse(from, to));
    }

    @GetMapping("/api/v1/vendor-billing/reports/export")
    @PreAuthorize(ADMIN)
    @Operation(summary = "One report as an Excel file (report = margins, scorecard or fixed)")
    public ResponseEntity<byte[]> export(@RequestParam String report,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        byte[] file = reports.export(report, from, to);
        String name = "vendor-billing-%s-%s-to-%s.xlsx".formatted(report.replaceAll("[^a-z]", ""), from, to);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(file);
    }
}
