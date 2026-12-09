package com.courier.modules.finance.api.dto;

import com.courier.modules.finance.domain.UpiApp;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Body of {@code POST /api/v1/branch-wallet/cash-handovers/give} (V247). */
@Schema(name = "GiveCashRequest", description = "Money a company admin sent to a user; it adds to their outstanding cash")
public record GiveCashRequest(
        @Schema(description = "The user's branch; omit it for your own branch") UUID branchId,
        @NotNull @Schema(description = "Who got the money: an active user of the branch") UUID userId,
        @NotNull
        @DecimalMin(value = "0.01", message = "must be greater than zero")
        @DecimalMax(value = "10000000.00", message = "must not exceed 10,000,000")
        @Digits(integer = 10, fraction = 2)
        @Schema(example = "2000.00") BigDecimal amount,
        @Schema(description = "GOOGLE_PAY, PHONEPE, PAYTM or OTHER_UPI (default)") UpiApp app,
        @Size(max = 100) @Schema(description = "UPI transaction id (UTR)") String reference,
        @Size(max = 450) String remarks,
        @Schema(description = "Day it was sent (IST); today when omitted") LocalDate givenOn,
        @Size(max = 500) @Schema(description = "Screenshot URL from .../upload-proof; optional") String proofImageUrl
) {
}
