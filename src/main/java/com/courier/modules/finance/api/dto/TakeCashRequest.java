package com.courier.modules.finance.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Body of {@code POST /api/v1/branch-wallet/cash-handovers/take} (V279). */
@Schema(name = "TakeCashRequest", description = "An amount a company admin takes off a user's petty cash, with a reason")
public record TakeCashRequest(
        @Schema(description = "The user's branch; omit it for your own branch") UUID branchId,
        @NotNull @Schema(description = "Whose petty cash to debit: an active user of the branch") UUID userId,
        @NotNull
        @DecimalMin(value = "0.01", message = "must be greater than zero")
        @DecimalMax(value = "10000000.00", message = "must not exceed 10,000,000")
        @Digits(integer = 10, fraction = 2)
        @Schema(example = "500.00") BigDecimal amount,
        @NotBlank @Size(max = 450) @Schema(description = "Why, e.g. handed to the wrong user by mistake") String reason,
        @Schema(description = "Day it applies (IST); today when omitted") LocalDate takenOn
) {
}
