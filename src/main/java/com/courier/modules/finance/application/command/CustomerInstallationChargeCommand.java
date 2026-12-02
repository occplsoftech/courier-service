package com.courier.modules.finance.application.command;

import java.math.BigDecimal;
import java.util.UUID;

/** The installation charge (with GST) of a customer's portal booking, debited from their wallet once per booking (V212). */
public record CustomerInstallationChargeCommand(UUID customerId, BigDecimal amount, UUID bookingId, String reference) {
}
