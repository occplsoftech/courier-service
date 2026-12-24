package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.application.storage.SignedLinks;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.PartnerStatus;
import com.courier.modules.shipment.domain.PartnerStatusPort;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.UserLookupPort;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ShipmentMapperPartnerStatusTest {

    private final PartnerStatusPort port = mock(PartnerStatusPort.class);
    private final ShipmentMapper mapper = new ShipmentMapper(mock(UserLookupPort.class), mock(SignedLinks.class));

    private Shipment shipment() {
        Shipment s = Shipment.builder().build();
        s.setId(UUID.randomUUID());
        s.setStatus(ShipmentStatus.OUT_FOR_DELIVERY);
        return s;
    }

    @Test
    void partnerStatusNullForUntracked() {
        mapper.setPartnerStatuses(port);
        Shipment s = shipment();

        assertThat(mapper.toResponse(s, List.of(), null, List.of(), null).partnerStatus()).isNull();
        verify(port, never()).forShipments(anyCollection());
    }

    @Test
    void partnerStatusFilledWhenTracked() {
        mapper.setPartnerStatuses(port);
        Shipment s = shipment();
        s.setForwarderNumber("BD1");
        DeliveryAssignment a = new DeliveryAssignment();
        a.setCoLoaderId(UUID.randomUUID());
        PartnerStatus ps = new PartnerStatus("Bluedart", "INT", "In Transit, Pune hub", "2026-12-14 09:10:00",
                Instant.parse("2026-12-14T04:00:00Z"), "NONE", null);
        when(port.forShipments(List.of(s.getId()))).thenReturn(Map.of(s.getId(), ps));

        assertThat(mapper.toResponse(s, List.of(), a, List.of(), null).partnerStatus()).isEqualTo(ps);
    }

    @Test
    void partnerStatusFilledForADeliveryUserRunWithForwardingNumber() {
        mapper.setPartnerStatuses(port);
        Shipment s = shipment();
        s.setForwarderNumber("21177224084");
        DeliveryAssignment a = new DeliveryAssignment();
        a.setDeliveryUserId(UUID.randomUUID());
        PartnerStatus ps = new PartnerStatus("Bluedart", "INT", "In Transit", null, Instant.now(), "NONE", null);
        when(port.forShipments(List.of(s.getId()))).thenReturn(Map.of(s.getId(), ps));

        assertThat(mapper.toResponse(s, List.of(), a, List.of(), null).partnerStatus()).isEqualTo(ps);
    }

    @Test
    void drsRowsCarryPartnerStatus() {
        mapper.setPartnerStatuses(port);
        UUID id = UUID.randomUUID();
        PartnerStatus ps = new PartnerStatus("Bluedart", "DEL", "Delivered", null, Instant.now(), "DELIVERED", null);
        when(port.forShipments(List.of(id))).thenReturn(Map.of(id, ps));
        ShipmentService.DrsShipmentRow row = new ShipmentService.DrsShipmentRow(id, "OC1", "OC1", "R", "A", "C", null, null,
                ShipmentStatus.OUT_FOR_DELIVERY, null, null, null, null, null, null, null, null, "BD1",
                LocalDate.of(2026, 12, 10));
        ShipmentService.DrsDetail d = new ShipmentService.DrsDetail(null, UUID.randomUUID(), LocalDate.now(), "DRS000123",
                List.of(row), null, false);

        assertThat(mapper.toResponse(d).shipments().get(0).partnerStatus()).isEqualTo(ps);
        assertThat(mapper.toResponse(d).shipments().get(0).bookingDate()).isEqualTo(LocalDate.of(2026, 12, 10));
    }
}
