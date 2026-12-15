package com.courier.modules.vendorbilling.costing;

import com.courier.modules.manifest.application.ManifestBranchGuard;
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

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The THC cost estimate: created roles only price manifests they may open. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ManifestCostCheckTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID MANIFEST = UUID.randomUUID();

    @Mock private CostSources sources;
    @Mock private CostLineService costLines;
    @Mock private ManifestBranchGuard branchGuard;

    private ManifestCostCheck check;

    @BeforeEach
    void setUp() {
        check = new ManifestCostCheck(sources, costLines, branchGuard);
        CompanyContext.setCompanyId(COMPANY);
        when(sources.forwardingWork(any(), any(), any())).thenReturn(List.of());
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
    @DisplayName("pricing another branch's manifest 404s through the permission-free guard, before any pricing")
    void estimateIsHeldToTheCallersBranch() {
        signedInAs("JYOTI_ROLE");
        org.mockito.Mockito.doThrow(new ResourceNotFoundException("Manifest", MANIFEST))
                .when(branchGuard).requireVisibleIfCreatedRole(MANIFEST);

        assertThatThrownBy(() -> check.estimate(MANIFEST, null)).isInstanceOf(ResourceNotFoundException.class);
        verify(sources, never()).forwardingWork(any(), any(), any());
    }

    @Test
    @DisplayName("a created role prices their own branch's manifest")
    void createdRoleEstimatesOwnManifest() {
        signedInAs("JYOTI_ROLE");

        assertThat(check.estimate(MANIFEST, null).legs()).isEmpty();
        verify(branchGuard).requireVisibleIfCreatedRole(MANIFEST);
        verify(sources).forwardingWork(any(), any(), any());
    }

    @Test
    @DisplayName("a built-in role's estimate is unchanged (the guard is a no-op for them)")
    void builtInEstimateIsUnchanged() {
        signedInAs(Roles.BRANCH_MANAGER);

        assertThat(check.estimate(MANIFEST, null).legs()).isEmpty();
    }
}
