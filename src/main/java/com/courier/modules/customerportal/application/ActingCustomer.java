package com.courier.modules.customerportal.application;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Who a customer-portal request acts for, resolved from the signed-in account.
 *
 * <p>{@code customerId} is the account's own customer: every write (booking, wallet, address book, API keys) uses it.
 * {@code visibleCustomerIds} is what the account may READ: its own customer plus every sub-customer below it (the customers
 * it registered, at any depth). Never a parent or a sibling. Always contains {@code customerId}.
 */
public record ActingCustomer(UUID companyId, UUID userId, UUID customerId, Set<UUID> visibleCustomerIds) {

    public ActingCustomer {
        Set<UUID> all = new LinkedHashSet<>();
        all.add(customerId);
        if (visibleCustomerIds != null) {
            all.addAll(visibleCustomerIds);
        }
        visibleCustomerIds = Collections.unmodifiableSet(all);
    }

    /** The account's own customer only (no sub-customers). */
    public ActingCustomer(UUID companyId, UUID userId, UUID customerId) {
        this(companyId, userId, customerId, Set.of());
    }

    /** Whether rows of this customer may be shown to the account (its own or one of its sub-customers). */
    public boolean canSee(UUID customer) {
        return customer != null && visibleCustomerIds.contains(customer);
    }

    /** The same request acting as {@code owner} — only for bookkeeping on a row {@link #canSee already authorised}. */
    public ActingCustomer as(UUID owner) {
        if (!canSee(owner)) {
            throw new IllegalArgumentException("Not a customer this account can see");
        }
        return owner.equals(customerId) ? this : new ActingCustomer(companyId, userId, owner);
    }
}
