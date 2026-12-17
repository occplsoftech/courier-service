package com.courier.modules.vendorbilling.api;

import com.courier.modules.vendorbilling.costing.CostLineQueryService;
import com.courier.modules.vendorbilling.costing.CostLineQueryService.Detail;
import com.courier.modules.vendorbilling.costing.CostLineQueryService.Filter;
import com.courier.modules.vendorbilling.costing.CostLineQueryService.LineView;
import com.courier.modules.vendorbilling.costing.CostLineQueryService.StatusTotal;
import com.courier.modules.vendorbilling.costing.CostLineService;
import com.courier.modules.vendorbilling.costing.CostLineService.Backfill;
import com.courier.modules.vendorbilling.domain.CostLineStatus;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Cost lines: what each partner is owed for each handover, priced from its rate card. Company admin. */
@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Cost Lines", description = "Partner cost per handover, unpriced work, and pricing past work")
public class CostLineController {

    private static final String ADMIN = "hasRole('COMPANY_ADMIN')";

    private final CostLineQueryService query;
    private final CostLineService service;
    private final com.courier.modules.vendorbilling.statement.RateRefreshService refresh;

    public record SearchView(PageResponse<LineView> page, List<StatusTotal> totals) {
    }

    public record PriceResult(int priced, int unpriced) {
    }

    @GetMapping("/api/v1/cost-lines")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Cost lines for a period, with totals by status")
    public ApiResponse<SearchView> search(@RequestParam(required = false) UUID partnerId,
                                          @RequestParam(required = false) Leg leg,
                                          @RequestParam(required = false) CostLineStatus status,
                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                          @RequestParam(required = false) String q,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "25") int size) {
        var r = query.search(new Filter(partnerId, leg, status, from, to, q),
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)));
        return ApiResponse.success(new SearchView(PageResponse.from(r.page()), r.totals()));
    }

    @GetMapping("/api/v1/cost-lines/{id}")
    @PreAuthorize(ADMIN)
    @Operation(summary = "One cost line with its boxes and working")
    public ApiResponse<Detail> get(@PathVariable UUID id) {
        return ApiResponse.success(query.get(id));
    }

    @PostMapping("/api/v1/cost-lines/price-unpriced")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Price every unpriced line again (after adding a partner or approving a card)")
    public ApiResponse<PriceResult> priceUnpriced() {
        int[] n = service.priceUnpriced();
        return ApiResponse.success(new PriceResult(n[0], n[1]));
    }

    @PostMapping("/api/v1/cost-lines/backfill")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Price past handovers from a day (at most 62 days back); work already priced is skipped")
    public ApiResponse<Backfill> backfill(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from) {
        return ApiResponse.success(service.backfill(from));
    }

    @PostMapping("/api/v1/cost-lines/refresh")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Refresh rates: price past handovers again with today's weights and approved cards, and update "
            + "draft or sent statements (lines on accepted statements, disputed or noted lines are left as they are)")
    public ApiResponse<com.courier.modules.vendorbilling.statement.RateRefreshService.Result> refresh(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID partnerId) {
        return ApiResponse.success(refresh.refresh(from, to, partnerId));
    }
}
