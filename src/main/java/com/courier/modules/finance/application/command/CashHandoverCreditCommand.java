package com.courier.modules.finance.application.command;

import java.math.BigDecimal;
import java.util.UUID;

/** Credit the branch wallet with an approved cash handover or expense (see {@code WalletService#creditForCashHandover}). */
public record CashHandoverCreditCommand(UUID branchId, BigDecimal amount, UUID handoverId, String remarks) {
}
