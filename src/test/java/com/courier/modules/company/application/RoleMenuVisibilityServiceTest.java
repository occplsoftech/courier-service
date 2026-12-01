package com.courier.modules.company.application;

import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class RoleMenuVisibilityServiceTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final RoleMenuVisibilityService service = new RoleMenuVisibilityService(jdbc);

    @AfterEach
    void clear() { SecurityContextHolder.clearContext(); }

    private void signedIn(String... roles) {
        AuthenticatedUser p = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "u@x.in", Set.of(roles), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(p, null, p.authorities()));
    }

    @Test
    @DisplayName("saving a role's hidden menus replaces them: one row per menu, only those menus")
    void replacesHiddenMenus() {
        signedIn("COMPANY_ADMIN");
        assertThat(service.setHiddenForRole("booking_operator", List.of("msrtc", " msrtc-booking ", "msrtc", ""))).containsExactly("msrtc", "msrtc-booking");
        verify(jdbc, times(1)).update(org.mockito.ArgumentMatchers.startsWith("DELETE"), org.mockito.ArgumentMatchers.any(MapSqlParameterSource.class));
        ArgumentCaptor<MapSqlParameterSource> rows = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, times(2)).update(org.mockito.ArgumentMatchers.startsWith("INSERT"), rows.capture());
        assertThat(rows.getAllValues()).extracting(r -> r.getValue("r")).containsOnly("BOOKING_OPERATOR");
    }

    @Test
    @DisplayName("a company admin's menus cannot be hidden, and an admin is never shown fewer menus")
    void adminAlwaysSeesAll() {
        signedIn("COMPANY_ADMIN");
        assertThatThrownBy(() -> service.setHiddenForRole("COMPANY_ADMIN", List.of("users"))).isInstanceOf(BusinessRuleException.class);
        assertThat(service.hiddenForMe()).isEmpty();
        verify(jdbc, never()).update(anyString(), org.mockito.ArgumentMatchers.any(MapSqlParameterSource.class));
    }

    @Test
    @DisplayName("hidden for me: only menus hidden from every one of my roles")
    void hiddenForEveryRole() {
        signedIn("BOOKING_OPERATOR", "BRANCH_MANAGER");
        service.hiddenForMe();
        ArgumentCaptor<MapSqlParameterSource> args = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).query(org.mockito.ArgumentMatchers.contains("HAVING COUNT(DISTINCT h.role_code) = :n"), args.capture(),
                org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<RoleMenuVisibilityService.HiddenMenu>>any());
        assertThat(args.getValue().getValue("n")).isEqualTo(2);
    }

    @Test
    @DisplayName("no roles, nothing hidden and no query")
    void noRoles() {
        signedIn();
        assertThat(service.hiddenForMe()).isEmpty();
        verifyNoInteractions(jdbc);
    }
}
