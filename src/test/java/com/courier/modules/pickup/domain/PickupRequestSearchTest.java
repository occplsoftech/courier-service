package com.courier.modules.pickup.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class PickupRequestSearchTest {

    @Test
    @DisplayName("the Pickup Requests search finds a pickup by its shipment number, and still by its pickup number")
    void searchesShipmentNumber() {
        String query = Arrays.stream(PickupRequestRepository.class.getMethods()).filter(m -> m.getName().equals("search"))
                .findFirst().orElseThrow().getAnnotation(Query.class).value();
        assertThat(query).contains("lower(p.shipmentNo) like lower(concat('%', :search, '%'))")
                .contains("lower(p.pickupNo) like lower(concat('%', :search, '%'))");
    }
}
