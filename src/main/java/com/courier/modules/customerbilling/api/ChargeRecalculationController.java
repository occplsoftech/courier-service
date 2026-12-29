package com.courier.modules.customerbilling.api;

import com.courier.modules.customerbilling.application.ChargeRecalculationService;
import com.courier.modules.customerbilling.application.ChargeRecalculationService.Row;
import com.courier.modules.customerbilling.application.ChargeRecalculationService.RunView;
import com.courier.modules.customerbilling.domain.ChargeRecalculationRun;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Business Customer → Recalculate charges. {@code COMPANY_ADMIN} only (enforced on the service). */
@RestController
@RequestMapping("/api/v1/charge-recalculations")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Charge Recalculation", description = "Price a credit customer's bookings again from their current rate card")
public class ChargeRecalculationController {

    private final ChargeRecalculationService service;

    public record RowResponse(UUID shipmentId, String shipmentNumber, LocalDate bookingDate, String status,
                              BigDecimal previousAmount, BigDecimal newAmount, BigDecimal difference, String outcome,
                              String message, List<String> notes, String invoiceNumber, Boolean invoiceApproved,
                              List<com.courier.modules.shipment.application.ShipmentService.ChargePart> charges) {
    }

    public record PreviewResponse(UUID customerId, LocalDate from, LocalDate to, int shipments, int changes, int skipped,
                                  BigDecimal previousTotal, BigDecimal newTotal, BigDecimal difference,
                                  List<String> pendingInvoices, List<RowResponse> rows,
                                  /** Both echoed, so the screen knows this server applies them. */
                                  boolean roundOffOnly, boolean odaOnly) {
    }

    public record ApplyRequest(@NotNull UUID customerId, @NotNull LocalDate from, @NotNull LocalDate to,
                               List<UUID> shipmentIds, @NotNull @Size(min = 5, max = 500) String reason,
                               /** Only what rounding the weight up to the next full kg changes; null = everything. */
                               Boolean roundOffOnly,
                               /** Only the ODA charge and its GST, from today's ODA rates; null = everything. */
                               Boolean odaOnly) {
    }

    public record RunResponse(UUID id, UUID customerId, LocalDate from, LocalDate to, String reason, int shipmentsChanged,
                              int shipmentsSkipped, BigDecimal previousTotal, BigDecimal newTotal, BigDecimal difference,
                              String cancelledInvoices, String newInvoices, Instant runAt, String runBy,
                              List<RunLineResponse> lines) {
    }

    public record RunLineResponse(UUID shipmentId, String shipmentNumber, LocalDate bookingDate, BigDecimal previousAmount,
                                  BigDecimal newAmount, BigDecimal difference, String outcome, String message,
                                  String invoiceNumber, String newInvoiceNumber,
                                  List<com.courier.modules.shipment.application.ShipmentService.ChargePart> charges) {
    }

    private static ChargeRecalculationService.Scope scope(boolean roundOffOnly, boolean odaOnly) {
        if (roundOffOnly && odaOnly) {
            throw new com.courier.shared.exception.BusinessRuleException("Choose the weight round-off or ODA, not both.");
        }
        return odaOnly ? ChargeRecalculationService.Scope.ODA
                : roundOffOnly ? ChargeRecalculationService.Scope.ROUND_OFF : ChargeRecalculationService.Scope.EVERYTHING;
    }

    @GetMapping("/preview")
    @Operation(summary = "What a recalculation would do", description = "Nothing is written.")
    public ApiResponse<PreviewResponse> preview(@RequestParam UUID customerId,
                                                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                @RequestParam(defaultValue = "false") boolean roundOffOnly,
                                                @RequestParam(defaultValue = "false") boolean odaOnly) {
        var p = service.preview(customerId, from, to, scope(roundOffOnly, odaOnly));
        var t = p.totals();
        return ApiResponse.success(new PreviewResponse(p.customerId(), p.from(), p.to(), t.shipments(), t.changes(), t.skipped(),
                t.previousTotal(), t.newTotal(), t.difference(), p.pendingInvoices(),
                p.rows().stream().map(ChargeRecalculationController::row).toList(), roundOffOnly, odaOnly));
    }

    @PostMapping
    @Operation(summary = "Recalculate", description = "All or nothing. Pending invoices holding a changed shipment are cancelled and raised again.")
    public ApiResponse<RunResponse> apply(@Valid @RequestBody ApplyRequest r) {
        RunView v = service.apply(r.customerId(), r.from(), r.to(), r.shipmentIds(), r.reason(),
                scope(Boolean.TRUE.equals(r.roundOffOnly()), Boolean.TRUE.equals(r.odaOnly())));
        return ApiResponse.success(run(v.run(), v.runByName(), v), "Charges recalculated");
    }

    @GetMapping
    @Operation(summary = "The customer's earlier recalculations")
    public ApiResponse<List<RunResponse>> runs(@RequestParam UUID customerId) {
        return ApiResponse.success(service.runs(customerId).stream().map(s -> run(s.run(), s.runByName(), null)).toList());
    }

    @GetMapping("/{id}")
    @Operation(summary = "One recalculation with its shipments")
    public ApiResponse<RunResponse> get(@PathVariable UUID id) {
        RunView v = service.run(id);
        return ApiResponse.success(run(v.run(), v.runByName(), v));
    }

    private static RowResponse row(Row r) {
        var s = r.shipment();
        return new RowResponse(s.shipmentId(), s.shipmentNumber(), s.bookingDate(), s.status(), s.previousNet(), s.newNet(),
                s.previousNet() == null || s.newNet() == null ? null : s.newNet().subtract(s.previousNet()),
                s.outcome(), s.message(), s.notes(), r.invoice() == null ? null : r.invoice().number(),
                r.invoice() == null ? null : r.invoice().approved(), s.parts());
    }

    private static RunResponse run(ChargeRecalculationRun x, String by, RunView v) {
        return new RunResponse(x.getId(), x.getCustomerId(), x.getPeriodFrom(), x.getPeriodTo(), x.getReason(),
                x.getShipmentsChanged(), x.getShipmentsSkipped(), x.getPreviousTotal(), x.getNewTotal(),
                x.getNewTotal().subtract(x.getPreviousTotal()), x.getCancelledInvoices(), x.getNewInvoices(),
                x.getCreatedAt(), by,
                v == null ? null : v.lines().stream().map(l -> new RunLineResponse(l.getShipmentId(), l.getShipmentNumber(),
                        l.getBookingDate(), l.getPreviousAmount(), l.getNewAmount(),
                        l.getNewAmount() == null || l.getPreviousAmount() == null ? null : l.getNewAmount().subtract(l.getPreviousAmount()),
                        l.getOutcome(), l.getMessage(), l.getInvoiceNumber(), l.getNewInvoiceNumber(),
                        ChargeRecalculationService.detailsOf(l.getChargeDetails()))).toList());
    }
}
