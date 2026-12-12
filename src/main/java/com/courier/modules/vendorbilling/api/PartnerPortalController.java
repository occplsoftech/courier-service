package com.courier.modules.vendorbilling.api;

import com.courier.modules.vendorbilling.costing.CostLineQueryService;
import com.courier.modules.vendorbilling.costing.CostLineQueryService.Detail;
import com.courier.modules.vendorbilling.costing.CostLineQueryService.Filter;
import com.courier.modules.vendorbilling.costing.CostLineQueryService.LineView;
import com.courier.modules.vendorbilling.domain.CostLineStatus;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.portal.PartnerPortalService;
import com.courier.modules.vendorbilling.portal.PartnerPortalService.Me;
import com.courier.modules.vendorbilling.statement.StatementQueryService;
import com.courier.modules.vendorbilling.statement.StatementQueryService.StatementRow;
import com.courier.modules.vendorbilling.statement.StatementService.InvoiceCmd;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Phase 7: the partner portal. A delivery partner's branch manager sees its own cost lines and its statements once
 * sent, accepts or disputes them and sends its GST invoice. The statement page itself is {@code GET /api/v1/statements/{id}},
 * which lets the partner open its own sent statements. The file links are for admins and the partner alike.
 */
@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Partner Portal", description = "A delivery partner's own billing: cost lines, statements, disputes and invoices")
public class PartnerPortalController {

    private final PartnerPortalService portal;
    private final CostLineQueryService lines;
    private final StatementQueryService statements;

    public record SearchView(PageResponse<LineView> page, List<CostLineQueryService.StatusTotal> totals) {
    }

    public record Link(String url) {
    }

    @GetMapping("/api/v1/partner-portal/me")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "The partner the caller manages, and the statements waiting for it")
    public ApiResponse<Me> me() {
        return ApiResponse.success(portal.me());
    }

    @GetMapping("/api/v1/partner-portal/cost-lines")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "The partner's own cost lines for a period, with totals by status")
    public ApiResponse<SearchView> lines(@RequestParam(required = false) Leg leg,
                                         @RequestParam(required = false) CostLineStatus status,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(required = false) String q,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "25") int size) {
        var r = lines.searchForPartner(new Filter(null, leg, status, from, to, q),
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)));
        return ApiResponse.success(new SearchView(PageResponse.from(r.page()), r.totals()));
    }

    @GetMapping("/api/v1/partner-portal/cost-lines/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "One of the partner's cost lines with its working")
    public ApiResponse<Detail> line(@PathVariable UUID id) {
        return ApiResponse.success(lines.getForPartner(id));
    }

    @GetMapping("/api/v1/partner-portal/statements")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "The partner's statements, newest first (drafts are not shown)")
    public ApiResponse<PageResponse<StatementRow>> statements(@RequestParam(defaultValue = "0") int page,
                                                              @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.success(PageResponse.from(statements.forPartner(
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)))));
    }

    @PostMapping("/api/v1/partner-portal/statements/{id}/accept")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "The partner accepts its sent statement as it stands")
    public ApiResponse<StatementQueryService.Detail> accept(@PathVariable UUID id) {
        portal.accept(id);
        return ApiResponse.success(statements.detail(id));
    }

    @PostMapping(value = "/api/v1/partner-portal/statements/{id}/lines/{lineId}/dispute", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "The partner disputes one line, with its reason and an optional photo or PDF (5 MB)")
    public ApiResponse<StatementQueryService.Detail> dispute(@PathVariable UUID id, @PathVariable UUID lineId,
                                                             @RequestParam String reason,
                                                             @RequestParam(required = false) BigDecimal partnerAmount,
                                                             @RequestPart(name = "file", required = false) MultipartFile file) throws IOException {
        portal.dispute(id, lineId, reason, partnerAmount, file == null ? null : file.getBytes());
        return ApiResponse.success(statements.detail(id));
    }

    @PostMapping(value = "/api/v1/partner-portal/statements/{id}/invoice", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "The partner sends its GST invoice for an accepted statement, with the file (PDF or photo, 5 MB)")
    public ApiResponse<StatementQueryService.Detail> invoice(@PathVariable UUID id, @RequestParam String invoiceNo,
                                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate invoiceDate,
                                                             @RequestParam(required = false) String gstin,
                                                             @RequestParam BigDecimal taxable,
                                                             @RequestParam(required = false) BigDecimal gst,
                                                             @RequestPart(name = "file", required = false) MultipartFile file) throws IOException {
        portal.invoice(id, new InvoiceCmd(invoiceNo, invoiceDate, gstin, taxable, gst), file == null ? null : file.getBytes());
        return ApiResponse.success(statements.detail(id));
    }

    @GetMapping("/api/v1/statements/{id}/invoice-file")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "A link (valid 10 minutes) to the invoice file the partner sent")
    public ApiResponse<Link> invoiceFile(@PathVariable UUID id) {
        return ApiResponse.success(new Link(portal.invoiceFileLink(id)));
    }

    @GetMapping("/api/v1/line-disputes/{id}/evidence")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "A link (valid 10 minutes) to the photo or PDF attached to a dispute")
    public ApiResponse<Link> evidence(@PathVariable UUID id) {
        return ApiResponse.success(new Link(portal.evidenceLink(id)));
    }
}
