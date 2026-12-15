package com.courier.modules.vendorbilling.costing;

import com.courier.modules.manifest.application.ManifestService;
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
    @Mock private ManifestService manifestService;

    private ManifestCostCheck check;

    @BeforeEach
    void setUp() {
        check = new ManifestCostCheck(sources, costLines);
        check.setManifestService(manifestService);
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
    @DisplayName("a created role cannot price another branch's manifest: the manifest read 404s first")
    void createdRoleEstimateIsHeldToTheirBranch() {
        signedInAs("JYOTI_ROLE");
        when(manifestService.getById(MANIFEST)).thenThrow(new ResourceNotFoundException("Manifest", MANIFEST));

        assertThatThrownBy(() -> check.estimate(MANIFEST, null)).isInstanceOf(ResourceNotFoundException.class);
        verify(sources, never()).forwardingWork(any(), any(), any());
    }

    @Test
    @DisplayName("a built-in role's estimate does not read the manifest, as before")
    void builtInEstimateIsUnchanged() {
        signedInAs(Roles.BRANCH_MANAGER);

        assertThat(check.estimate(MANIFEST, null).legs()).isEmpty();
        verify(manifestService, never()).getById(any());
    }
}
