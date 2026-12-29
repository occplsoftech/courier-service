package com.courier.modules.shipment.api;

import com.courier.modules.shipment.api.dto.BulkTrackRequest;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Bulk Shipment Tracking shows where each shipment goes, state included, as the shipment list does. */
@ExtendWith(MockitoExtension.class)
class BulkTrackDestinationTest {

    @Mock ShipmentService shipmentService;
    @Mock ShipmentMapper mapper;
    @InjectMocks ShipmentController controller;

    @Test
    void rowsCarryTheDeliveryDistrictAndState() {
        Shipment s = new Shipment();
        s.setId(UUID.randomUUID());
        s.setShipmentNumber("700001");
        when(shipmentService.bulkTrack(List.of("700001"))).thenReturn(List.of(s));
        when(shipmentService.deliveryPlacesFor(List.of(s.getId())))
                .thenReturn(Map.of(s.getId(), new ShipmentService.DeliveryPlace("LATUR", "MAHARASHTRA")));

        controller.bulkTrack(new BulkTrackRequest(List.of("700001")));

        verify(mapper).toSummary(eq(s), any(), any(), any(), any(), any(), any(), eq(List.of()), eq("LATUR"), eq("MAHARASHTRA"));
    }

    @Test
    void theListNamesWhoDeliveredAndAsksOnlyForDeliveredShipments() {
        Shipment delivered = new Shipment();
        delivered.setId(UUID.randomUUID());
        delivered.setStatus(ShipmentStatus.DELIVERED);
        Shipment booked = new Shipment();
        booked.setId(UUID.randomUUID());
        booked.setStatus(ShipmentStatus.BOOKED);
        when(shipmentService.search(any(), any())).thenReturn(new PageImpl<>(List.of(delivered, booked)));
        when(shipmentService.handlersFor(List.of(delivered.getId())))
                .thenReturn(Map.of(delivered.getId(), new ShipmentService.Handlers("Asha", "Ravi Patil")));

        controller.list(null, PageRequest.of(0, 20));

        verify(mapper).toSummary(eq(delivered), any(), any(), any(), any(), any(), any(), eq(List.of()), any(), any(), eq("Ravi Patil"));
        verify(mapper).toSummary(eq(booked), any(), any(), any(), any(), any(), any(), eq(List.of()), any(), any(), eq(null));
    }
}
