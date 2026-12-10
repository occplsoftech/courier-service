package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.ShipmentExpenseService;
import com.courier.modules.shipment.domain.ShipmentExpense;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/shipments/{shipmentId}/expenses")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Shipment Expenses", description = "Additional charges / expenses added after booking, billed with the shipment")
public class ShipmentExpenseController {

    private final ShipmentExpenseService service;

    public record ExpenseRequest(BigDecimal amount, String reason) {
    }

    public record ExpenseResponse(UUID id, BigDecimal amount, String reason, Instant createdAt, UUID createdBy) {
        static ExpenseResponse of(ShipmentExpense e) {
            return new ExpenseResponse(e.getId(), e.getAmount(), e.getReason(), e.getCreatedAt(), e.getCreatedBy());
        }
    }

    public record ExpenseListResponse(List<ExpenseResponse> items, BigDecimal total, boolean billed) {
    }

    @GetMapping
    @Operation(summary = "A shipment's additional charges / expenses",
            description = "`billed` = the shipment is on a live invoice; its charges can no longer change.")
    public ApiResponse<ExpenseListResponse> list(@PathVariable UUID shipmentId) {
        var l = service.list(shipmentId);
        return ApiResponse.success(new ExpenseListResponse(l.items().stream().map(ExpenseResponse::of).toList(), l.total(), l.billed()));
    }

    @PostMapping
    @Operation(summary = "Add an additional charge / expense",
            description = "Company admin, branch manager or booking operator. Amount > 0 and a reason are required. "
                    + "Billed on the customer's invoice as entered (no GST). Refused once the shipment is invoiced or cancelled.")
    public ResponseEntity<ApiResponse<ExpenseResponse>> add(@PathVariable UUID shipmentId, @RequestBody ExpenseRequest request) {
        ShipmentExpense e = service.add(shipmentId, request == null ? null : request.amount(), request == null ? null : request.reason());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(ExpenseResponse.of(e), "Charge added"));
    }

    @DeleteMapping("/{expenseId}")
    @Operation(summary = "Remove an additional charge / expense", description = "Refused once the shipment is invoiced.")
    public ApiResponse<Void> remove(@PathVariable UUID shipmentId, @PathVariable UUID expenseId) {
        service.remove(shipmentId, expenseId);
        return ApiResponse.success("Charge removed");
    }
}
