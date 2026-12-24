package com.courier.modules.pincodedemand.api;

import com.courier.modules.pincodedemand.application.PincodeDemandService;
import com.courier.modules.pincodedemand.application.PincodeDemandService.DemandRow;
import com.courier.modules.pincodedemand.application.PincodeDemandService.Plan;
import com.courier.modules.pincodedemand.application.PincodeDemandService.Request;
import com.courier.modules.pincodedemand.application.PincodeDemandService.Show;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The monthly demand report and the office's decision for each PIN code on it. */
@Validated
@RestController
@RequestMapping("/api/v1/pincode-demand")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "PIN code demand")
public class PincodeDemandController {

    private static final String PINCODE = "[1-9][0-9]{5}";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final PincodeDemandService service;

    public record ReportResponse(YearMonth month, LocalDate startsOn, int pincodes, int requests, Map<Show, Long> counts,
                                 PageResponse<DemandRow> rows) {
    }

    @GetMapping
    @Operation(summary = "PIN codes asked for in a month that we did not serve, most asked first",
            description = "month as 2026-12. One request is one customer (or person) on one day.")
    public ApiResponse<ReportResponse> report(@RequestParam YearMonth month, @RequestParam(required = false) Show show,
                                              @RequestParam(required = false) String search,
                                              @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        PincodeDemandService.Report r = service.report(month, show, search, page, size);
        return ApiResponse.success(new ReportResponse(r.month(), r.startsOn(), r.pincodes(), r.requests(), r.counts(),
                PageResponse.from(r.rows())));
    }

    @GetMapping("/export")
    @Operation(summary = "The month's report as an Excel file")
    public ResponseEntity<byte[]> export(@RequestParam YearMonth month, @RequestParam(required = false) Show show,
                                         @RequestParam(required = false) String search) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"pincode-demand-" + month + ".xlsx\"")
                .contentType(MediaType.parseMediaType(XLSX)).body(service.export(month, show, search));
    }

    @GetMapping("/{pincode}/requests")
    @Operation(summary = "Who asked for one PIN code in a month (company admin)")
    public ApiResponse<List<Request>> requests(@PathVariable @Pattern(regexp = PINCODE) String pincode, @RequestParam YearMonth month) {
        return ApiResponse.success(service.requests(pincode, month));
    }

    @PutMapping("/{pincode}/switch-on")
    @Operation(summary = "Switch a PIN code on from the 1st of next month, delivered by a branch (company admin)")
    public ApiResponse<Plan> switchOn(@PathVariable @Pattern(regexp = PINCODE) String pincode, @RequestParam UUID branchId) {
        return ApiResponse.success(service.switchOn(pincode, branchId), "Planned");
    }

    @PutMapping("/{pincode}/watch")
    @Operation(summary = "Keep a PIN code on the list without switching it on (company admin)")
    public ApiResponse<Plan> watch(@PathVariable @Pattern(regexp = PINCODE) String pincode) {
        return ApiResponse.success(service.watch(pincode), "Watching");
    }

    @DeleteMapping("/{pincode}/plan")
    @Operation(summary = "Undo the decision for a PIN code (company admin)")
    public ApiResponse<Void> clear(@PathVariable @Pattern(regexp = PINCODE) String pincode) {
        service.clear(pincode);
        return ApiResponse.success(null, "Decision removed");
    }
}
