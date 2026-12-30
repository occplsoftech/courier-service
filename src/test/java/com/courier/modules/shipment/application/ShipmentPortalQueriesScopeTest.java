package com.courier.modules.shipment.application;

import com.courier.modules.pod.domain.PodVerificationRepository;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.BranchLookupPort;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAssetRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Which customers' shipments a portal account may read: its own and its sub-customers', nobody else's. */
class ShipmentPortalQueriesScopeTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID PARENT = UUID.randomUUID();
    private static final UUID SUB = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();

    private final ShipmentRepository repository = mock(ShipmentRepository.class);
    private final ShipmentStatusHistoryRepository history = mock(ShipmentStatusHistoryRepository.class);
    private final ShipmentPortalQueries queries = new ShipmentPortalQueries(repository, history, mock(BranchLookupPort.class),
            mock(DeliveryAssignmentRepository.class), mock(ShipmentAssetRepository.class), mock(PodVerificationRepository.class),
            mock(FileStoragePort.class));

    private Shipment shipmentOf(UUID customer) {
        Shipment s = Shipment.builder().shipmentNumber("PUN-1").status(ShipmentStatus.BOOKED).businessCustomerId(customer).build();
        s.setId(UUID.randomUUID());
        when(repository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        when(history.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of());
        return s;
    }

    @Test
    @DisplayName("a parent account opens its sub-customer's shipment, labelled with that customer")
    void parentSeesSubCustomerShipment() {
        Shipment s = shipmentOf(SUB);

        assertThat(queries.timeline(COMPANY, Set.of(PARENT, SUB), s.getId()))
                .hasValueSatisfying(t -> assertThat(t.shipment().customerId()).isEqualTo(SUB));
    }

    @Test
    @DisplayName("a sub-customer's account cannot open its parent's shipment")
    void subCannotSeeParent() {
        Shipment s = shipmentOf(PARENT);

        assertThat(queries.timeline(COMPANY, Set.of(SUB), s.getId())).isEmpty();
    }

    @Test
    @DisplayName("another customer's shipment, or one with no customer, is not found")
    void otherCustomerRefused() {
        Shipment other = shipmentOf(OTHER);
        Shipment none = shipmentOf(null);

        assertThat(queries.timeline(COMPANY, Set.of(PARENT, SUB), other.getId())).isEmpty();
        assertThat(queries.timeline(COMPANY, Set.of(PARENT, SUB), none.getId())).isEmpty();
    }

    @Test
    @DisplayName("lists and counts query the whole visible set; an empty set reads nothing")
    void listsUseTheSet() {
        when(repository.findBranchBookedForBusinessCustomers(any(), any(), any(), any(), any()))
                .thenReturn(org.springframework.data.domain.Page.empty());
        queries.branchBooked(COMPANY, Set.of(PARENT, SUB), Instant.EPOCH, Instant.now(), PageRequest.of(0, 20));
        org.mockito.Mockito.verify(repository).findBranchBookedForBusinessCustomers(org.mockito.ArgumentMatchers.eq(COMPANY),
                org.mockito.ArgumentMatchers.eq(Set.of(PARENT, SUB)), any(), any(), any());

        ShipmentRepository untouched = mock(ShipmentRepository.class);
        ShipmentPortalQueries q = new ShipmentPortalQueries(untouched, history, mock(BranchLookupPort.class),
                mock(DeliveryAssignmentRepository.class), mock(ShipmentAssetRepository.class), mock(PodVerificationRepository.class),
                mock(FileStoragePort.class));
        assertThat(q.statusCounts(COMPANY, Set.of())).containsEntry(ShipmentStatus.BOOKED, 0L);
        assertThat(q.recent(COMPANY, Set.of(), 5)).isEmpty();
        assertThat(q.branchBooked(COMPANY, Set.of(), Instant.EPOCH, Instant.now(), PageRequest.of(0, 20))).isEmpty();
        verifyNoInteractions(untouched);
    }

    @Test
    @DisplayName("a loading sheet the parcel was taken off again is not among the customer's steps")
    void removalFromALoadingSheetIsNotAStep() {
        Shipment s = shipmentOf(SUB);
        java.time.Instant at = java.time.Instant.parse("2026-12-26T07:00:00Z");
        when(history.findAllByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(List.of(
                com.courier.modules.shipment.domain.ShipmentStatusHistory.builder().status(ShipmentStatus.BOOKED).changedAt(at).build(),
                com.courier.modules.shipment.domain.ShipmentStatusHistory.builder().previousStatus(ShipmentStatus.BOOKED)
                        .status(ShipmentStatus.MANIFEST_CREATED).changedAt(at.plusSeconds(60)).build(),
                com.courier.modules.shipment.domain.ShipmentStatusHistory.builder().previousStatus(ShipmentStatus.MANIFEST_CREATED)
                        .status(ShipmentStatus.BOOKED).remarks("Removed from manifest").changedAt(at.plusSeconds(120)).build()));

        assertThat(queries.timeline(COMPANY, Set.of(SUB), s.getId()))
                .hasValueSatisfying(t -> assertThat(t.steps()).extracting(step -> step.status()).containsExactly(ShipmentStatus.BOOKED));
    }
}
