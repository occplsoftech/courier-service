package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.UserLookupPort;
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

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The permission-free own-branch check other modules use for created roles. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShipmentBranchGuardTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID BOOKING = UUID.randomUUID();
    private static final UUID DELIVERY = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();
    private static final UUID SHIPMENT = UUID.randomUUID();

    @Mock private ShipmentRepository shipments;
    @Mock private UserLookupPort userLookup;
    private ShipmentBranchGuard guard;

    @BeforeEach
    void setUp() {
        guard = new ShipmentBranchGuard(shipments, userLookup);
        CompanyContext.setCompanyId(COMPANY);
        Shipment s = new Shipment();
        s.setId(SHIPMENT);
        s.setBookingBranchId(BOOKING);
        s.setDeliveryBranchId(DELIVERY);
        when(shipments.findByIdWithinCompany(SHIPMENT, COMPANY)).thenReturn(Optional.of(s));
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

    @Test
    @DisplayName("counter desk check: own branch passes, another branch or none is not found, a manager is never looked up")
    void deskOwnBranch() {
        signedInAs("BOOKING_OPERATOR");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(BOOKING));
        assertThatCode(() -> guard.requireOwnBranchIfBookingDesk(SHIPMENT)).doesNotThrowAnyException();
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(OTHER));
        assertThatThrownBy(() -> guard.requireOwnBranchIfBookingDesk(SHIPMENT)).isInstanceOf(ResourceNotFoundException.class);
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> guard.requireOwnBranchIfBookingDesk(SHIPMENT)).isInstanceOf(ResourceNotFoundException.class);

        org.mockito.Mockito.clearInvocations(userLookup);
        signedInAs(Roles.BRANCH_MANAGER);
        assertThatCode(() -> guard.requireOwnBranchIfBookingDesk(SHIPMENT)).doesNotThrowAnyException();
        verify(userLookup, never()).branchOf(any(), any());
    }

    @Test
    @DisplayName("a created role passes for a shipment touching their branch")
    void createdRoleOwnBranchPasses() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(DELIVERY));
        assertThatCode(() -> guard.requireOwnBranchIfCreatedRole(SHIPMENT)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("a created role gets 404 for another branch's shipment, an unknown one, or with no branch")
    void createdRoleElsewhereIsNotFound() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(OTHER));
        assertThatThrownBy(() -> guard.requireOwnBranchIfCreatedRole(SHIPMENT)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> guard.requireOwnBranchIfCreatedRole(UUID.randomUUID())).isInstanceOf(ResourceNotFoundException.class);
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> guard.requireOwnBranchIfCreatedRole(SHIPMENT)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("a built-in role is never checked")
    void builtInIsNotChecked() {
        signedInAs(Roles.BRANCH_MANAGER);
        assertThatCode(() -> guard.requireOwnBranchIfCreatedRole(UUID.randomUUID())).doesNotThrowAnyException();
        verify(userLookup, never()).branchOf(any(), any());
        verify(shipments, never()).findByIdWithinCompany(any(), any());
    }
}
