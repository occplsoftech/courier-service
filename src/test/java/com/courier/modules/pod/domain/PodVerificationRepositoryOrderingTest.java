package com.courier.modules.pod.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** Unit-level check (no database) that "latest verification" means the newest stored row. */
class PodVerificationRepositoryOrderingTest {

    @Test
    @DisplayName("the per-shipment query is ordered newest first by createdAt")
    void queryOrdersNewestFirst() throws NoSuchMethodException {
        Query query = PodVerificationRepository.class
                .getMethod("findAllByShipmentIdWithinCompany", UUID.class, UUID.class)
                .getAnnotation(Query.class);
        assertThat(query.value().toLowerCase()).contains("order by v.createdat desc");
    }

    @Test
    @DisplayName("findLatest takes the first row of that newest-first list")
    void latestIsFirstRow() {
        PodVerificationRepository repo = Mockito.mock(PodVerificationRepository.class, Mockito.CALLS_REAL_METHODS);
        UUID shipment = UUID.randomUUID(), company = UUID.randomUUID();
        PodVerification newest = PodVerification.builder().shipmentId(shipment).build();
        PodVerification older = PodVerification.builder().shipmentId(shipment).build();
        when(repo.findAllByShipmentIdWithinCompany(shipment, company)).thenReturn(List.of(newest, older));

        assertThat(repo.findLatestByShipmentIdWithinCompany(shipment, company)).containsSame(newest);
    }
}
