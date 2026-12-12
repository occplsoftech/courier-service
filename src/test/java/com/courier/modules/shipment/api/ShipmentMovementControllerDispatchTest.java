package com.courier.modules.shipment.api;

import com.courier.modules.manifest.application.ManifestService;
import com.courier.modules.manifest.application.VehicleService;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.shipment.application.DeliveryUpdationService;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The dispatch response counts the manifest's shipments after the dispatch has committed. That count must not go
 *  through {@code search}, which refuses DELIVERY_PERSON: a user with an office role and DELIVERY_PERSON would get a 403
 *  for a dispatch that went through. */
class ShipmentMovementControllerDispatchTest {

    private final ShipmentService shipmentService = mock(ShipmentService.class);
    private final ManifestService manifestService = mock(ManifestService.class);
    private final ShipmentMovementController controller = new ShipmentMovementController(
            mock(DeliveryUpdationService.class), shipmentService, manifestService,
            mock(VehicleService.class), mock(ShipmentMapper.class));

    @Test
    @DisplayName("dispatchCountsWithoutSearch: the count comes from countOnManifest, never the guarded search")
    void dispatchCountsWithoutSearch() {
        Manifest manifest = Manifest.builder().build();
        manifest.setId(UUID.randomUUID());
        when(manifestService.dispatch(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(manifest);
        when(shipmentService.countOnManifest(manifest.getId(), Set.of(ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN)))
                .thenReturn(3L);

        var response = controller.dispatch(new com.courier.modules.shipment.api.dto.DispatchManifestRequest(
                manifest.getId(), UUID.randomUUID(), UUID.randomUUID(), null, null, null, null, null, null, null, null, null));

        assertThat(response.data().shipmentCount()).isEqualTo(3);
        verify(shipmentService, never()).search(any(ShipmentCriteria.class), any(Pageable.class));
    }
}
