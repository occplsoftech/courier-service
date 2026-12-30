package com.courier.modules.shipment.api.report;

import com.courier.modules.shipment.application.report.StaffMisReportService;
import com.courier.modules.shipment.application.report.StaffMisReportService.ColumnFilter;
import com.courier.modules.shipment.application.report.StaffMisReportService.Filter;
import com.courier.modules.shipment.application.report.StaffMisReportService.Report;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Staff MIS reports (MIS, Account MIS, Shipment report): a page on screen, the whole range as Excel. */
@RestController
@RequestMapping("/api/v1/mis-reports")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Reports")
public class StaffMisReportController {

    private final StaffMisReportService service;

    @GetMapping("/{report}")
    @Operation(summary = "One page of an MIS report",
            description = "report: MIS, ACCOUNT, SHIPMENT, NEW_ACCOUNT, NEW_BOOKING or UNBILLED (company admin). from/to are booking dates, inclusive, at most a year apart. "
                    + "A branch user only sees their own branch's shipments.")
    public ApiResponse<StaffMisReportService.Table> page(@PathVariable String report,
                                                        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                        @RequestParam(required = false) UUID branchId,
                                                        @RequestParam(required = false) UUID businessCustomerId,
                                                        @RequestParam(defaultValue = "false") boolean includeCancelled,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.success(service.page(report(report),
                new Filter(from, to, branchId, businessCustomerId, includeCancelled), page, size));
    }

    @GetMapping("/{report}/export")
    @Operation(summary = "An MIS report as an Excel file, headed as the company's MIS workbook (up to 50,000 rows)")
    public ResponseEntity<byte[]> export(@PathVariable String report,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(required = false) UUID branchId,
                                         @RequestParam(required = false) UUID businessCustomerId,
                                         @RequestParam(defaultValue = "false") boolean includeCancelled) {
        return file(report(report), new Filter(from, to, branchId, businessCustomerId, includeCancelled));
    }

    /** The GET parameters plus {@code columns}, the filters set on the headings: in a body, as a list of picked values can
     *  be longer than a URL may be. */
    public record Search(LocalDate from, LocalDate to, UUID branchId, UUID businessCustomerId, boolean includeCancelled,
                         Map<String, ColumnFilter> columns, Integer page, Integer size) {
        Filter filter() {
            return new Filter(from, to, branchId, businessCustomerId, includeCancelled, columns);
        }
    }

    @PostMapping("/{report}/search")
    @Operation(summary = "One page of an MIS report, filtered by column", description = "Column filters: SHIPMENT only.")
    public ApiResponse<StaffMisReportService.Table> search(@PathVariable String report, @RequestBody Search search) {
        return ApiResponse.success(service.page(report(report), search.filter(),
                search.page() == null ? 0 : search.page(), search.size() == null ? 50 : search.size()));
    }

    @PostMapping("/{report}/export")
    @Operation(summary = "An MIS report filtered by column, as an Excel file (up to 50,000 rows)")
    public ResponseEntity<byte[]> exportSearch(@PathVariable String report, @RequestBody Search search) {
        return file(report(report), search.filter());
    }

    @PostMapping("/{report}/values/{column}")
    @Operation(summary = "The different values of a column, for its heading's filter",
            description = "Within the dates and every other column's filter. At most 500; q narrows them. SHIPMENT only.")
    public ApiResponse<StaffMisReportService.ColumnValues> values(@PathVariable String report, @PathVariable String column,
                                                                 @RequestParam(required = false) String q,
                                                                 @RequestBody Search search) {
        return ApiResponse.success(service.values(report(report), search.filter(), column, q));
    }

    @PostMapping("/unbilled/billable")
    @Operation(summary = "Every shipment of the unbilled report that can be billed", description = "All pages, within the dates and "
            + "filters; those without a rate are left out. Bill them with POST /customer-invoices/generate and `shipmentIds`.")
    public ApiResponse<java.util.List<StaffMisReportService.Billable>> billable(@RequestBody Search search) {
        return ApiResponse.success(service.billable(search.filter()));
    }

    private ResponseEntity<byte[]> file(Report r, Filter filter) {
        byte[] file = service.export(r, filter);
        String name = r.name().toLowerCase(Locale.ROOT).replace('_', '-') + "-mis-" + filter.from() + "-to-" + filter.to() + ".xlsx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(file);
    }

    private static Report report(String name) {
        try {
            return Report.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new com.courier.shared.exception.BusinessRuleException("Unknown report: choose MIS, ACCOUNT, SHIPMENT, NEW_ACCOUNT, NEW_BOOKING or UNBILLED.");
        }
    }
}
