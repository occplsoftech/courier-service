package com.courier.modules.finance.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One wallet's entries of one direction over a period, added up by the database. */
public record WalletPeriodTotal(UUID walletId, TransactionType type, BigDecimal amount, long entries, Instant lastAt) {
}
