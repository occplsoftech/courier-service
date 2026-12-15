package com.courier.modules.manifest.application;

import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.manifest.domain.ManifestStatus;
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

/** The permission-free manifest own-branch check other modules use for created roles. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ManifestBranchGuardTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID BOOKING = UUID.randomUUID();
    private static final UUID DELIVERY = UUID.randomUUID();

    @Mock private ManifestRepository manifests;
    @Mock private UserLookupPort userLookup;
    private ManifestBranchGuard guard;
    private Manifest manifest;

    @BeforeEach
    void setUp() {
        guard = new ManifestBranchGuard(manifests, userLookup);
        CompanyContext.setCompanyId(COMPANY);
        manifest = Manifest.builder().manifestNumber("MFT-1").bookingBranchId(BOOKING).deliveryBranchId(DELIVERY)
                .status(ManifestStatus.CREATED).build();
        manifest.setId(UUID.randomUUID());
        when(manifests.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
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
    @DisplayName("a created role passes for a manifest booked at their branch, or one dispatched to it")
    void createdRoleOwnManifestPasses() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(BOOKING));
        assertThatCode(() -> guard.requireVisibleIfCreatedRole(manifest.getId())).doesNotThrowAnyException();
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(DELIVERY));
        manifest.setStatus(ManifestStatus.DISPATCHED);
        assertThatCode(() -> guard.requireVisibleIfCreatedRole(manifest.getId())).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("a created role gets 404 for a draft addressed to them, another branch's manifest, or with no branch")
    void createdRoleElsewhereIsNotFound() {
        signedInAs("JYOTI_ROLE");
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(DELIVERY));
        assertThatThrownBy(() -> guard.requireVisibleIfCreatedRole(manifest.getId())).isInstanceOf(ResourceNotFoundException.class);
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.of(UUID.randomUUID()));
        assertThatThrownBy(() -> guard.requireVisibleIfCreatedRole(manifest.getId())).isInstanceOf(ResourceNotFoundException.class);
        when(userLookup.branchOf(CALLER, COMPANY)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> guard.requireVisibleIfCreatedRole(manifest.getId())).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("a built-in role is never checked")
    void builtInIsNotChecked() {
        signedInAs(Roles.BRANCH_MANAGER);
        assertThatCode(() -> guard.requireVisibleIfCreatedRole(UUID.randomUUID())).doesNotThrowAnyException();
        verify(userLookup, never()).branchOf(any(), any());
        verify(manifests, never()).findByIdWithinCompany(any(), any());
    }
}
