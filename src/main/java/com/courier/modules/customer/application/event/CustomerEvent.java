package com.courier.modules.customer.application.event;

import com.courier.modules.customer.domain.CustomerType;

import java.time.Instant;
import java.util.UUID;

/**
 * Domain events published by Customer Management. Sealed, consumed
 * {@code @TransactionalEventListener(AFTER_COMMIT)} — nothing reacts to a customer whose
 * transaction rolled back. In-process, like the branch events.
 *
 * <p>Published only for a customer someone <em>created on purpose</em>
 * ({@code CustomerService.create}). Not for the customers {@code findOrCreateForBooking}
 * makes on the fly for every sender and receiver of a booking: those are contact records,
 * not clients, and reacting to them (for example by opening a wallet) would fill the system
 * with accounts nobody uses.
 */
public sealed interface CustomerEvent {

    UUID customerId();

    UUID companyId();

    Instant occurredAt();

    /**
     * A customer was saved through {@code CustomerService.update}, with the email it now has (null when cleared).
     * Published on every save, not only when the email changed, so a portal login that drifted from the
     * customer's email is put right by saving the customer. Consumed synchronously, inside the update's
     * transaction: if the email cannot become the login (another account uses it), the save is refused.
     */
    record CustomerEmailSaved(UUID customerId, UUID companyId, String email, Instant occurredAt) implements CustomerEvent {
    }

    record CustomerCreated(UUID customerId, UUID companyId, String customerCode, CustomerType customerType,
                           Instant occurredAt) implements CustomerEvent {
    }
}
