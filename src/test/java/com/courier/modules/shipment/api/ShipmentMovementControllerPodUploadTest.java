package com.courier.modules.shipment.api;

import com.courier.modules.manifest.application.ManifestService;
import com.courier.modules.manifest.application.VehicleService;
import com.courier.modules.shipment.application.DeliveryUpdationService;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** {@code POST /shipment-movement/{id}/pod-upload} is office-only: a delivery person's POD goes through the app's
 *  {@code /shipments/{id}/pod/verify}, which still reaches {@code uploadPodFile} internally. */
class ShipmentMovementControllerPodUploadTest {

    private final ShipmentService shipmentService = mock(ShipmentService.class);
    private final ShipmentMovementController controller = new ShipmentMovementController(
            mock(DeliveryUpdationService.class), shipmentService, mock(ManifestService.class),
            mock(VehicleService.class), mock(ShipmentMapper.class));
    private final MockMultipartFile file = new MockMultipartFile("file", "p.jpg", "image/jpeg", new byte[]{1, 2});

    private static void signedIn(String role) {
        AuthenticatedUser p = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "u@x.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("deliveryPersonCannotUseRawPodUpload: 403, nothing stored")
    void deliveryPersonCannotUseRawPodUpload() {
        signedIn(Roles.DELIVERY_PERSON);
        assertThatThrownBy(() -> controller.uploadPodFile(UUID.randomUUID(), file, "PHOTO"))
                .isInstanceOf(ForbiddenException.class);
        verify(shipmentService, never()).uploadPodFile(any(), any());
    }

    @Test
    @DisplayName("officeRawPodUploadUnchanged")
    void officeRawPodUploadUnchanged() {
        signedIn(Roles.OPERATOR);
        UUID id = UUID.randomUUID();
        when(shipmentService.uploadPodFile(eq(id), any())).thenReturn("https://pod/p.jpg");
        assertThat(controller.uploadPodFile(id, file, "PHOTO").data().url()).isEqualTo("https://pod/p.jpg");
    }
}
