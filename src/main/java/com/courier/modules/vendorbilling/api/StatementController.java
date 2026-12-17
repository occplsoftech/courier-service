package com.courier.modules.vendorbilling.api;

import com.courier.modules.vendorbilling.domain.DisputeOutcome;
import com.courier.modules.vendorbilling.domain.DisputeStatus;
import com.courier.modules.vendorbilling.domain.NoteStatus;
import com.courier.modules.vendorbilling.domain.NoteType;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.modules.vendorbilling.domain.StatementStatus;
import com.courier.modules.vendorbilling.statement.AdjustmentNoteService;
import com.courier.modules.vendorbilling.statement.AdjustmentNoteService.NoteCmd;
import com.courier.modules.vendorbilling.statement.StatementQueryService;
import com.courier.modules.vendorbilling.statement.StatementQueryService.Detail;
import com.courier.modules.vendorbilling.statement.StatementQueryService.DisputeRow;
import com.courier.modules.vendorbilling.statement.StatementQueryService.NoteRow;
import com.courier.modules.vendorbilling.statement.StatementQueryService.StatementRow;
import com.courier.modules.vendorbilling.statement.StatementQueryService.TdsRow;
import com.courier.modules.vendorbilling.statement.StatementQueryService.ToPay;
import com.courier.modules.vendorbilling.statement.StatementService;
import com.courier.modules.vendorbilling.statement.StatementService.Generated;
import com.courier.modules.vendorbilling.statement.StatementService.InvoiceCmd;
import com.courier.modules.vendorbilling.statement.StatementService.PaymentCmd;
import com.courier.modules.vendorbilling.statement.StatementService.ResolveCmd;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import com.courier.shared.exception.BusinessRuleException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

/** Partner statements, notes, disputes, payments and TDS (vendor billing phase 4). Company admin; approvers read. */
@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Partner Statements", description = "Monthly partner statements, credit/debit notes, disputes, invoices, payments, TDS")
public class StatementController {

    private static final String ADMIN = "hasRole('COMPANY_ADMIN')";

    private final StatementService service;
    private final StatementQueryService query;
    private final AdjustmentNoteService notes;
    private final com.courier.modules.vendorbilling.statement.RateRefreshService refresh;

    /** A statement's refresh: what changed, and the statement as it is now. */
    public record RefreshedStatement(com.courier.modules.vendorbilling.statement.RateRefreshService.Result result, Detail statement) {
    }

    public record DisputeBody(UUID costLineId, String reason, BigDecimal partnerAmount) {
    }

    public record IdsBody(List<UUID> ids) {
    }

    // ---------------------------------------------------------------- statements

    @GetMapping("/api/v1/statements")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Statements, newest month first")
    public ApiResponse<PageResponse<StatementRow>> search(@RequestParam(required = false) String period,
                                                          @RequestParam(required = false) StatementStatus status,
                                                          @RequestParam(required = false) UUID partnerId,
                                                          @RequestParam(defaultValue = "0") int page,
                                                          @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.success(PageResponse.from(query.search(period, status, partnerId,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)))));
    }

    @PostMapping("/api/v1/statements/generate")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Build a month's statements (idempotent per partner and month)")
    public ApiResponse<Generated> generate(@RequestParam String period, @RequestParam(required = false) UUID partnerId) {
        return ApiResponse.success(service.generate(month(period), partnerId));
    }

    @GetMapping("/api/v1/statements/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "One statement with its lines, notes, disputes, invoice and payment")
    public ApiResponse<Detail> get(@PathVariable UUID id) {
        return ApiResponse.success(query.detail(id));
    }

    @PostMapping("/api/v1/statements/{id}/refresh-rates")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Price a draft or sent statement's lines again with today's weights and approved cards, and update its totals")
    public ApiResponse<RefreshedStatement> refreshRates(@PathVariable UUID id) {
        var r = refresh.refreshStatement(id);
        return ApiResponse.success(new RefreshedStatement(r, query.detail(id)));
    }

    @PostMapping("/api/v1/statements/{id}/send")
    @PreAuthorize(ADMIN)
    public ApiResponse<Detail> send(@PathVariable UUID id) {
        service.send(id);
        return ApiResponse.success(query.detail(id));
    }

    @PostMapping("/api/v1/statements/{id}/dispute")
    @PreAuthorize(ADMIN)
    @Operation(summary = "The partner disputes a line: it leaves the statement until resolved")
    public ApiResponse<Detail> dispute(@PathVariable UUID id, @RequestBody DisputeBody body) {
        service.dispute(id, body.costLineId(), body.reason(), body.partnerAmount());
        return ApiResponse.success(query.detail(id));
    }

    @PostMapping("/api/v1/statements/{id}/accept")
    @PreAuthorize(ADMIN)
    public ApiResponse<Detail> accept(@PathVariable UUID id) {
        service.accept(id);
        return ApiResponse.success(query.detail(id));
    }

    @PostMapping("/api/v1/statements/{id}/invoice")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Record the partner's GST invoice and match it")
    public ApiResponse<Detail> invoice(@PathVariable UUID id, @RequestBody InvoiceCmd body) {
        service.recordInvoice(id, body);
        return ApiResponse.success(query.detail(id));
    }

    @PostMapping("/api/v1/statements/{id}/submit")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Send for approval")
    public ApiResponse<Detail> submit(@PathVariable UUID id) {
        service.submit(id);
        return ApiResponse.success(query.detail(id));
    }

    @PostMapping("/api/v1/statements/{id}/pay")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Record the payment of an approved statement")
    public ApiResponse<Detail> pay(@PathVariable UUID id, @RequestBody PaymentCmd body) {
        service.pay(id, body);
        return ApiResponse.success(query.detail(id));
    }

    @PostMapping("/api/v1/statements/{id}/receive")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Record money received from the partner for a receivable")
    public ApiResponse<Detail> receive(@PathVariable UUID id, @RequestBody PaymentCmd body) {
        service.receive(id, body);
        return ApiResponse.success(query.detail(id));
    }

    @DeleteMapping("/api/v1/statements/{id}")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Withdraw a draft or sent statement: its lines and notes bill again")
    public ApiResponse<Void> withdraw(@PathVariable UUID id) {
        service.withdraw(id);
        return ApiResponse.success(null);
    }

    // ---------------------------------------------------------------- payments and TDS

    @GetMapping("/api/v1/statements/to-pay")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Approved statements waiting for payment")
    public ApiResponse<List<ToPay>> toPay() {
        return ApiResponse.success(query.toPay());
    }

    @PostMapping("/api/v1/statements/bank-file")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Bank upload file (CSV) for approved statements; all of them when no ids are given")
    public ResponseEntity<byte[]> bankFile(@RequestBody(required = false) IdsBody body) {
        byte[] csv = query.bankFile(body == null || body.ids() == null ? List.of() : body.ids());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"partner-payments-" + StatementService.today() + ".csv\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(csv);
    }

    @GetMapping("/api/v1/statements/tds-register")
    @PreAuthorize(ADMIN)
    @Operation(summary = "TDS deducted in a financial year (fy=2026 is April 2026 to March 2027)")
    public ApiResponse<List<TdsRow>> tds(@RequestParam int fy) {
        if (fy < 2020 || fy > 2100) throw new BusinessRuleException("Choose a financial year.");
        return ApiResponse.success(query.tdsRegister(fy));
    }

    // ---------------------------------------------------------------- notes and disputes

    @GetMapping("/api/v1/adjustment-notes")
    @PreAuthorize(ADMIN)
    public ApiResponse<PageResponse<NoteRow>> notes(@RequestParam(required = false) UUID partnerId,
                                                    @RequestParam(required = false) NoteStatus status,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.success(PageResponse.from(query.notes(partnerId, status,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)))));
    }

    public record NoteBody(UUID partnerId, PartnerRole role, NoteType type, BigDecimal amount, String reason, UUID costLineId) {
    }

    @PostMapping("/api/v1/adjustment-notes")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Raise a credit or debit note; it is billed once approved")
    public ApiResponse<NoteRow> raise(@RequestBody NoteBody b) {
        return ApiResponse.success(query.note(notes.raise(new NoteCmd(b.partnerId(), b.role(), b.type(), b.amount(), b.reason(),
                b.costLineId())).getId()));
    }

    @GetMapping("/api/v1/adjustment-notes/{id}")
    @PreAuthorize("isAuthenticated()")
    public ApiResponse<NoteRow> note(@PathVariable UUID id) {
        return ApiResponse.success(query.note(id));
    }

    @GetMapping("/api/v1/line-disputes")
    @PreAuthorize(ADMIN)
    public ApiResponse<List<DisputeRow>> disputes(@RequestParam(required = false) DisputeStatus status,
                                                  @RequestParam(required = false) UUID partnerId) {
        return ApiResponse.success(query.disputes(status, partnerId));
    }

    public record ResolveBody(DisputeOutcome outcome, String resolution, NoteType noteType, BigDecimal noteAmount) {
    }

    @PostMapping("/api/v1/line-disputes/{id}/resolve")
    @PreAuthorize(ADMIN)
    @Operation(summary = "Resolve a dispute: our amount stands, a note for the difference, or the line is withdrawn")
    public ApiResponse<List<DisputeRow>> resolve(@PathVariable UUID id, @RequestBody ResolveBody b) {
        service.resolve(id, new ResolveCmd(b.outcome(), b.resolution(), b.noteType(), b.noteAmount()));
        return ApiResponse.success(query.disputes(null, null));
    }

    private static YearMonth month(String period) {
        try {
            return YearMonth.parse(period);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new BusinessRuleException("Give the month as YYYY-MM.");
        }
    }
}
