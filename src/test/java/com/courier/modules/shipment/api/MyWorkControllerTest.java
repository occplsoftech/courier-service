package com.courier.modules.shipment.api;

import com.courier.modules.manifest.api.ManifestMapper;
import com.courier.modules.manifest.application.ManifestService;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestShipmentAggregate;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MyWorkControllerTest {

    private static final UUID ME = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();

    private final ShipmentService shipmentService = mock(ShipmentService.class);
    private final ManifestService manifestService = mock(ManifestService.class);
    private final ShipmentMapper shipmentMapper = new ShipmentMapper(
            mock(com.courier.modules.shipment.domain.UserLookupPort.class),
            mock(com.courier.modules.shipment.application.storage.SignedLinks.class));
    private final ManifestMapper manifestMapper = mock(ManifestMapper.class);
    private final com.courier.modules.shipment.application.MyDeliveriesService myDeliveries =
            mock(com.courier.modules.shipment.application.MyDeliveriesService.class);
    private final com.courier.modules.shipment.application.SelfDrsService selfDrs =
            mock(com.courier.modules.shipment.application.SelfDrsService.class);
    private MyWorkController controller;

    @BeforeEach
    void setUp() {
        controller = new MyWorkController(shipmentService, manifestService, shipmentMapper, manifestMapper, selfDrs, myDeliveries);
        AuthenticatedUser p = new AuthenticatedUser(ME, UUID.randomUUID(), "d@x.test",
                Set.of(Roles.DELIVERY_PERSON), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static ShipmentService.DrsSummary run(UUID user, String no) {
        return run(user, no, LocalDate.of(2026, 12, 1));
    }

    private static ShipmentService.DrsSummary run(UUID user, String no, LocalDate runDate) {
        return new ShipmentService.DrsSummary(user, BRANCH, runDate, no, 3, 1, 2, null);
    }

    @Test
    @DisplayName("meDrsIncludesPreviousUtcDayNewestFirst")
    void meDrsIncludesPreviousUtcDayNewestFirst() {
        LocalDate d = LocalDate.of(2026, 12, 1);
        // listDrs is asked for d-1..d only, so a d-2 run never comes back; the mock honours that contract.
        when(shipmentService.listDrs(d.minusDays(1), d, null)).thenReturn(List.of(
                run(ME, "DRS-PREV", d.minusDays(1)), run(ME, "DRS-TODAY", d), run(OTHER, "DRS-X", d)));

        var out = controller.myDrs(d).data();

        verify(shipmentService).listDrs(d.minusDays(1), d, null);
        assertThat(out).extracting("drsNumber").containsExactly("DRS-TODAY", "DRS-PREV");
    }

    @Test
    @DisplayName("meDrsReturnsOnlyCallersRuns")
    void meDrsReturnsOnlyCallersRuns() {
        LocalDate d = LocalDate.of(2026, 12, 1);
        when(shipmentService.listDrs(d.minusDays(1), d, null)).thenReturn(List.of(run(ME, "DRS1"), run(OTHER, "DRS2")));

        var out = controller.myDrs(d).data();

        assertThat(out).extracting("drsNumber").containsExactly("DRS1");
        assertThat(out).extracting("deliveryUserId").containsOnly(ME);
    }

    @Test
    @DisplayName("meDrsDefaultsToTodayIndia")
    void meDrsDefaultsToTodayIndia() {
        // 2026-12-01 20:00Z is already 2026-12-02 01:30 in India.
        controller.setClock(Clock.fixed(Instant.parse("2026-12-01T20:00:00Z"), ZoneId.of("UTC")));
        LocalDate expected = LocalDate.of(2026, 12, 2);
        when(shipmentService.listDrs(expected.minusDays(1), expected, null)).thenReturn(List.of(run(ME, "DRS9")));

        var out = controller.myDrs(null).data();

        verify(shipmentService).listDrs(expected.minusDays(1), expected, null);
        assertThat(out).hasSize(1);
    }

    @Test
    @DisplayName("meThcReturnsDispatchedWhereDriver")
    void meThcReturnsDispatchedWhereDriver() {
        Manifest m = new Manifest();
        m.setId(UUID.randomUUID());
        when(manifestService.findDispatchedForCurrentDriver()).thenReturn(List.of(m));
        var resp = mock(com.courier.modules.manifest.api.dto.ManifestResponse.class);
        when(manifestMapper.toResponse(any(Manifest.class), any(ManifestShipmentAggregate.class))).thenReturn(resp);
        when(shipmentService.findByManifestIds(List.of(m.getId()))).thenReturn(List.of());

        var out = controller.myThc().data();

        assertThat(out).containsExactly(resp);
        verify(manifestService).findDispatchedForCurrentDriver();
    }

    @Test
    @DisplayName("deliveriesReturnsServiceResult")
    void deliveriesReturnsServiceResult() {
        var result = new com.courier.modules.shipment.application.MyDeliveriesService.MyDeliveries(List.of(), List.of(),
                List.of(), new com.courier.modules.shipment.application.MyDeliveriesService.Counts(0, 0, 0, 0));
        when(myDeliveries.mine()).thenReturn(result);

        assertThat(controller.myDeliveries().data()).isSameAs(result);
    }

    @Test
    void checkReturnsVerdict() {
        var verdict = new com.courier.modules.shipment.application.SelfDrsService.SelfDrsCheck(
                true, false, UUID.randomUUID(), "AWB1", "S-1", null, "Asha", "411038", null, null);
        when(selfDrs.check("AWB1")).thenReturn(verdict);

        assertThat(controller.checkSelfDrs("AWB1").data()).isSameAs(verdict);
    }

    @Test
    void postReturnsDrsNumberAndRows() {
        UUID id = UUID.randomUUID();
        UUID vehicle = UUID.randomUUID();
        var result = new com.courier.modules.shipment.application.SelfDrsService.SelfDrsResult("DRS-9", List.of(
                new com.courier.modules.shipment.application.SelfDrsService.SelfDrsResult.Row(id, "AWB1", "S-1", true, null)));
        when(selfDrs.start(List.of(id), vehicle)).thenReturn(result);

        var out = controller.startSelfDrs(new com.courier.modules.shipment.api.dto.SelfDrsRequest(List.of(id), vehicle)).data();

        assertThat(out.drsNumber()).isEqualTo("DRS-9");
        assertThat(out.rows()).hasSize(1);
    }

    @Test
    void requestLimitsAreDeclared() throws Exception {
        var field = com.courier.modules.shipment.api.dto.SelfDrsRequest.class.getDeclaredMethod("shipmentIds");
        var size = field.getAnnotation(jakarta.validation.constraints.Size.class);
        assertThat(size).isNotNull();
        assertThat(size.max()).isEqualTo(100);
        assertThat(field.getAnnotation(jakarta.validation.constraints.NotEmpty.class)).isNotNull();
    }

    @Test
    void endpointsAreForDeliveryBoysOnly() throws Exception {
        for (String name : List.of("checkSelfDrs", "startSelfDrs")) {
            var m = java.util.Arrays.stream(MyWorkController.class.getMethods()).filter(x -> x.getName().equals(name))
                    .findFirst().orElseThrow();
            assertThat(m.getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class).value())
                    .contains("DELIVERY_PERSON").contains("DELIVERY_OPERATOR");
        }
    }
}
