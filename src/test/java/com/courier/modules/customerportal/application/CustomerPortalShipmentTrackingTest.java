package com.courier.modules.customerportal.application;

import com.courier.modules.shipment.application.ShipmentPortalQueries;
import com.courier.modules.shipment.application.ShipmentPortalQueries.PortalShipment;
import com.courier.modules.shipment.application.ShipmentPortalQueries.PortalStep;
import com.courier.modules.shipment.application.ShipmentPortalQueries.PortalTimeline;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerPortalShipmentTrackingTest {

    private static final ActingCustomer ACTING = new ActingCustomer(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private final CurrentCustomerResolver resolver = mock(CurrentCustomerResolver.class);
    private final ShipmentPortalQueries queries = mock(ShipmentPortalQueries.class);
    private final CustomerPortalShipmentTracking service = new CustomerPortalShipmentTracking(resolver, queries,
            new PortalCustomerLabels(mock(com.courier.modules.customer.application.CustomerPortalLookup.class)));

    @BeforeEach
    void setUp() {
        when(resolver.require()).thenReturn(ACTING);
    }

    @Test
    @DisplayName("the list reads booking dates as whole India days and caps the page size at 50")
    void listBounds() {
        Page<PortalShipment> empty = new PageImpl<>(List.of());
        when(queries.branchBooked(eq(ACTING.companyId()), eq(ACTING.visibleCustomerIds()), any(), any(), any())).thenReturn(empty);

        service.list(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), 2, 500);

        verify(queries).branchBooked(ACTING.companyId(), ACTING.visibleCustomerIds(), Instant.parse("2026-11-30T18:30:00Z"),
                Instant.parse("2026-12-31T18:30:00Z"), Pageable.ofSize(50).withPage(2));
    }

    @Test
    @DisplayName("no dates lists every shipment; a start after the end is refused")
    void listOpenAndInvalid() {
        when(queries.branchBooked(any(), org.mockito.ArgumentMatchers.<java.util.Collection<UUID>>any(), any(), any(), any())).thenReturn(new PageImpl<>(List.of()));

        service.list(null, null, 0, 20);
        verify(queries).branchBooked(ACTING.companyId(), ACTING.visibleCustomerIds(), Instant.EPOCH, Instant.parse("9999-01-01T00:00:00Z"),
                Pageable.ofSize(20).withPage(0));

        assertThatThrownBy(() -> service.list(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 1), 0, 20))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("tracking carries the proof of delivery with every uploaded file")
    void trackingWithPod() {
        UUID id = UUID.randomUUID();
        PortalShipment s = new PortalShipment(id, "PUN-1", "2611", LocalDate.of(2026, 12, 1), ShipmentStatus.DELIVERED, "Ravi", 1,
                null, null, Instant.now());
        when(queries.timeline(ACTING.companyId(), ACTING.visibleCustomerIds(), id)).thenReturn(Optional.of(new PortalTimeline(s, List.of(
                new PortalStep(ShipmentStatus.BOOKED, Instant.parse("2026-12-01T05:00:00Z"), "Pune"),
                new PortalStep(ShipmentStatus.DELIVERED, Instant.parse("2026-12-02T05:00:00Z"), "Mumbai")))));
        when(queries.proofOfDelivery(ACTING.companyId(), id)).thenReturn(Optional.of(new ShipmentPortalQueries.Pod("PUN-1", "2611", "Ravi",
                null, "https://p", null, false, List.of(new ShipmentPortalQueries.PodFile("PROOF", "Proof photo", "https://x", false, null)))));

        var t = service.track(id);

        assertThat(t.steps()).extracting(CustomerPortalShipmentTracking.Step::status).containsExactly("DELIVERED", "BOOKED");
        assertThat(t.proofOfDelivery().photoUrl()).isEqualTo("https://p");
        assertThat(t.proofOfDelivery().files()).singleElement().satisfies(f -> assertThat(f.label()).isEqualTo("Proof photo"));
    }

    @Test
    @DisplayName("a parent account lists its sub-customers' shipments too, each labelled with its customer")
    void parentListsSubCustomerShipments() {
        UUID sub = UUID.randomUUID();
        ActingCustomer parent = new ActingCustomer(ACTING.companyId(), ACTING.userId(), ACTING.customerId(), java.util.Set.of(sub));
        when(resolver.require()).thenReturn(parent);
        var lookup = mock(com.courier.modules.customer.application.CustomerPortalLookup.class);
        var subCustomer = com.courier.modules.customer.domain.Customer.builder().customerCode("C-9").firstName("Asha").lastName("").build();
        subCustomer.setId(sub);
        when(lookup.byIds(eq(ACTING.companyId()), any())).thenReturn(java.util.Map.of(sub, subCustomer));
        PortalShipment row = new PortalShipment(UUID.randomUUID(), "PUN-2", null, LocalDate.of(2026, 12, 1), ShipmentStatus.BOOKED, "Ravi",
                1, null, null, Instant.now(), false, sub, null, null);
        when(queries.branchBooked(eq(ACTING.companyId()), eq(parent.visibleCustomerIds()), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(row)));

        var page = new CustomerPortalShipmentTracking(resolver, queries, new PortalCustomerLabels(lookup)).list(null, null, 0, 20);

        assertThat(page.getContent()).singleElement().satisfies(r -> {
            assertThat(r.customerCode()).isEqualTo("C-9");
            assertThat(r.customerName()).isEqualTo(subCustomer.displayName());
        });
    }

    @Test
    @DisplayName("tracking a shipment outside the account and its sub-customers is 404")
    void otherShipmentNotFound() {
        UUID id = UUID.randomUUID();
        when(queries.timeline(ACTING.companyId(), ACTING.visibleCustomerIds(), id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.track(id)).isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        org.mockito.Mockito.verify(queries, org.mockito.Mockito.never()).proofOfDelivery(any(), any());
    }
}
