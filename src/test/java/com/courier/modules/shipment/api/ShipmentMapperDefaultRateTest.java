package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.storage.SignedLinks;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.UserLookupPort;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** The shipment detail response (GET /api/v1/shipments/{id}) carries the default-rate mark (V276). */
class ShipmentMapperDefaultRateTest {

    private final ShipmentMapper mapper = new ShipmentMapper(mock(UserLookupPort.class), mock(SignedLinks.class));

    private Shipment shipment(boolean defaultRate) {
        Shipment s = Shipment.builder().defaultRate(defaultRate).build();
        s.setId(UUID.randomUUID());
        s.setStatus(ShipmentStatus.BOOKED);
        return s;
    }

    @Test
    void defaultRateExposed() {
        assertThat(mapper.toResponse(shipment(true), List.of(), null, List.of(), null).defaultRate()).isTrue();
        assertThat(mapper.toResponse(shipment(false), List.of(), null, List.of(), null).defaultRate()).isFalse();
        assertThat(Shipment.builder().build().isDefaultRate()).as("a new shipment is unmarked").isFalse();
    }
}
