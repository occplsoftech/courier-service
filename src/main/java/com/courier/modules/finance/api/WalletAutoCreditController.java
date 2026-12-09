package com.courier.modules.finance.api;

import com.courier.modules.finance.application.WalletAutoCredit;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Branch wallet auto credit (V242): the company's floor / target / limit, and a branch's own floor and target. */
@RestController
@RequestMapping("/api/v1/branch-wallet/auto-credit")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Branch Wallet", description = "Prepaid wallet of a branch: balance, statement, money in and out")
public class WalletAutoCreditController {

    private final WalletAutoCredit service;

    public record ConfigRequest(@NotNull Boolean enabled,
                                @NotNull @DecimalMin("0.0") @Digits(integer = 15, fraction = 4) BigDecimal below,
                                @NotNull @DecimalMin("0.0") @Digits(integer = 15, fraction = 4) BigDecimal target,
                                @DecimalMin("0.0") @Digits(integer = 15, fraction = 4) BigDecimal maxDue) {}

    public record BranchRequest(Boolean enabled,
                                @DecimalMin("0.0") @Digits(integer = 15, fraction = 4) BigDecimal below,
                                @DecimalMin("0.0") @Digits(integer = 15, fraction = 4) BigDecimal target) {}

    @GetMapping
    @Operation(summary = "The company's auto credit: on/off, credit below, keep balance at, most a branch may owe")
    public ResponseEntity<ApiResponse<WalletAutoCredit.Config>> get() {
        return ResponseEntity.ok(ApiResponse.success(service.companyConfig()));
    }

    @PutMapping
    @Operation(summary = "Set the company's auto credit (company admin)")
    public ResponseEntity<ApiResponse<WalletAutoCredit.Config>> put(@Valid @RequestBody ConfigRequest body) {
        return ResponseEntity.ok(ApiResponse.success(service.saveCompanyConfig(
                new WalletAutoCredit.Config(body.enabled(), body.below(), body.target(), body.maxDue()))));
    }

    @GetMapping("/branches")
    @Operation(summary = "Each branch wallet's own auto credit values, what applies to it and what it owes")
    public ResponseEntity<ApiResponse<List<WalletAutoCredit.BranchSetting>>> branches() {
        return ResponseEntity.ok(ApiResponse.success(service.branches()));
    }

    @PutMapping("/branches/{branchId}")
    @Operation(summary = "A branch's own auto credit (company admin); a null field falls back to the company's")
    public ResponseEntity<ApiResponse<WalletAutoCredit.BranchSetting>> putBranch(@PathVariable UUID branchId,
                                                                               @Valid @RequestBody BranchRequest body) {
        return ResponseEntity.ok(ApiResponse.success(service.saveBranch(branchId, body.enabled(), body.below(), body.target())));
    }
}
