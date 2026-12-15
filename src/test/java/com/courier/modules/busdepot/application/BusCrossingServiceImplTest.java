package com.courier.modules.busdepot.application;

import com.courier.modules.busdepot.domain.BusCrossingRouteRepository;
import com.courier.modules.busdepot.domain.BusDepotRepository;
import com.courier.modules.busdepot.domain.ShipmentBusCrossing;
import com.courier.modules.busdepot.domain.ShipmentBusCrossingRepository;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Clearing a shipment's bus crossing: created roles are held to their own branch's shipments. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BusCrossingServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID SHIPMENT = UUID.randomUUID();

    @Mock private BusCrossingRouteRepository routes;
    @Mock private ShipmentBusCrossingRepository shipmentCrossings;
    @Mock private BusDepotRepository depots;
    @Mock private ShipmentService shipmentService;
    @Mock private AuditService auditService;
    @Mock private com.courier.modules.shipment.application.ShipmentBranchGuard branchGuard;

    private BusCrossingServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new BusCrossingServiceImpl(routes, shipmentCrossings, depots, shipmentService, auditService, branchGuard);
        CompanyContext.setCompanyId(COMPANY);
        when(shipmentCrossings.findByShipment(SHIPMENT, COMPANY))
                .thenReturn(Optional.of(ShipmentBusCrossing.builder().shipmentId(SHIPMENT).build()));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void signedInAs(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(CALLER, COMPANY, "ops@test.com", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private void branchGuardRefuses() {
        org.mockito.Mockito.doThrow(new ResourceNotFoundException("Shipment", SHIPMENT))
                .when(branchGuard).requireOwnBranchIfCreatedRole(SHIPMENT);
    }

    @Test
    @DisplayName("clearing another branch's shipment crossing 404s through the permission-free guard, nothing saved")
    void clearIsHeldToTheCallersBranch() {
        signedInAs("JYOTI_ROLE");
        branchGuardRefuses();

        assertThatThrownBy(() -> service.clearForShipment(SHIPMENT)).isInstanceOf(ResourceNotFoundException.class);
        verify(shipmentCrossings, never()).save(any());
        verify(shipmentService, never()).getById(any());
    }

    @Test
    @DisplayName("a created role clears their own branch's shipment crossing")
    void createdRoleClearsOwnBranchShipment() {
        signedInAs("JYOTI_ROLE");

        service.clearForShipment(SHIPMENT);

        verify(branchGuard).requireOwnBranchIfCreatedRole(SHIPMENT);
        verify(shipmentCrossings).save(any());
        verify(shipmentService, never()).getById(any());
    }

    @Test
    @DisplayName("reading another branch's shipment crossing 404s")
    void getIsHeldToTheCallersBranch() {
        signedInAs("JYOTI_ROLE");
        branchGuardRefuses();

        assertThatThrownBy(() -> service.getForShipment(SHIPMENT)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("a built-in role clears as before, without reading the shipment")
    void builtInClearIsUnchanged() {
        signedInAs(Roles.BRANCH_MANAGER);

        service.clearForShipment(SHIPMENT);

        verify(shipmentService, never()).getById(any());
        verify(shipmentCrossings).save(any());
    }
}
