package com.courier.modules.communication.application;

import com.courier.modules.communication.domain.SentMessage;
import com.courier.modules.communication.domain.SentMessageRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SentMessageServiceTest {

    private final SentMessageRepository repository = mock(SentMessageRepository.class);
    private final SentMessageService service = new SentMessageService(repository);

    @AfterEach
    void clear() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private static void signedIn(UUID companyId, String role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), companyId, "x@test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    private SentMessage message(UUID companyId) {
        SentMessage m = new SentMessage();
        m.setCompanyId(companyId);
        when(repository.findById(m.getId())).thenReturn(Optional.of(m));
        return m;
    }

    @Test
    void aCompanyAdminReadsOnlyTheirOwnCompanysMessages() {
        UUID mine = UUID.randomUUID();
        signedIn(mine, Roles.COMPANY_ADMIN);
        CompanyContext.setCompanyId(mine);
        SentMessage own = message(mine);
        SentMessage other = message(UUID.randomUUID());
        SentMessage platform = message(null);

        assertThat(service.get(own.getId())).isSameAs(own);
        assertThatThrownBy(() -> service.get(other.getId())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.get(platform.getId())).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void staffGivenThePermissionReadOnlyTheirOwnCompanysMessages() {
        UUID mine = UUID.randomUUID();
        signedIn(mine, "BRANCH_MANAGER");
        CompanyContext.setCompanyId(mine);
        SentMessage own = message(mine);
        SentMessage other = message(UUID.randomUUID());

        assertThat(service.get(own.getId())).isSameAs(own);
        assertThatThrownBy(() -> service.get(other.getId())).isInstanceOf(ResourceNotFoundException.class);
        assertThat(SentMessageService.READERS).contains("hasAuthority('SENT_MESSAGE_READ')");
    }

    @Test
    void aSuperAdminReadsEveryCompanyAndPlatformMessages() {
        // A super admin's token carries the platform's placeholder company; that must not narrow the log.
        UUID placeholder = UUID.fromString("00000000-0000-0000-0000-000000000001");
        signedIn(placeholder, Roles.SUPER_ADMIN);
        CompanyContext.setCompanyId(placeholder);
        SentMessage other = message(UUID.randomUUID());
        SentMessage platform = message(null);

        assertThat(service.get(other.getId())).isSameAs(other);
        assertThat(service.get(platform.getId())).isSameAs(platform);
    }

    @Test
    void anyoneElseWithNoCompanyIsRefused() {
        signedIn(null, Roles.COMPANY_ADMIN);
        SentMessage platform = message(null);
        assertThatThrownBy(() -> service.get(platform.getId())).isInstanceOf(AccessDeniedException.class);
    }
}
