package com.courier.modules.customer.application;

import com.courier.modules.customer.domain.CustomerAddressRepository;
import com.courier.modules.customer.domain.CustomerRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CustomerPortalLookupDescendantsTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private final CustomerRepository repository = mock(CustomerRepository.class);
    private final CustomerPortalLookup lookup = new CustomerPortalLookup(repository, mock(CustomerAddressRepository.class));

    @Test
    @DisplayName("collects sub-customers at every depth, never the customer itself")
    void everyDepth() {
        UUID root = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID(), a1 = UUID.randomUUID();
        when(repository.findChildIds(eq(COMPANY), any())).thenReturn(List.of());
        when(repository.findChildIds(COMPANY, Set.of(root))).thenReturn(List.of(a, b));
        when(repository.findChildIds(COMPANY, Set.of(a, b))).thenReturn(List.of(a1));

        assertThat(lookup.descendantIds(COMPANY, root)).containsExactlyInAnyOrder(a, b, a1);
    }

    @Test
    @DisplayName("a parent/child loop in the data stops instead of spinning, and leaves the customer itself out")
    void cycleStops() {
        UUID root = UUID.randomUUID(), a = UUID.randomUUID();
        when(repository.findChildIds(COMPANY, Set.of(root))).thenReturn(List.of(a));
        when(repository.findChildIds(COMPANY, Set.of(a))).thenReturn(List.of(root));

        assertThat(lookup.descendantIds(COMPANY, root)).containsExactly(a);
    }

    @Test
    @DisplayName("no sub-customers: empty")
    void none() {
        when(repository.findChildIds(eq(COMPANY), any())).thenReturn(List.of());

        assertThat(lookup.descendantIds(COMPANY, UUID.randomUUID())).isEmpty();
    }
}
