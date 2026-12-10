package com.courier.modules.company.infrastructure;

import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.DefaultRoleCatalog;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Riders on the Staff map: companies give their riders Delivery Person or Delivery Operator. */
class TrackingUserDirectoryTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    private final CompanyUserRepository users = mock(CompanyUserRepository.class);
    private final TrackingUserDirectory directory = new TrackingUserDirectory(users, mock(BranchRepository.class));

    @Test
    @SuppressWarnings("unchecked")
    void staffMapListsDeliveryOperatorsAsWellAsDeliveryPeople() {
        when(users.findActiveIdsWithAnyRole(any(), any(), any())).thenReturn(List.of());

        directory.activeDeliveryPeople(COMPANY, BRANCH);

        ArgumentCaptor<Collection<String>> roles = ArgumentCaptor.forClass(Collection.class);
        verify(users).findActiveIdsWithAnyRole(any(), any(), roles.capture());
        assertThat(roles.getValue()).containsExactlyInAnyOrder(Roles.DELIVERY_PERSON, DefaultRoleCatalog.DELIVERY_OPERATOR);
    }

    @Test
    @SuppressWarnings("unchecked")
    void deliveryOperatorsRouteUsesTheSameRoleRule() {
        when(users.countWithAnyRole(any(), any(), any())).thenReturn(0L);

        assertThat(directory.findDeliveryPerson(USER, COMPANY)).isEmpty();

        ArgumentCaptor<Collection<String>> roles = ArgumentCaptor.forClass(Collection.class);
        verify(users).countWithAnyRole(any(), any(), roles.capture());
        assertThat(roles.getValue()).containsExactlyInAnyOrder(Roles.DELIVERY_PERSON, DefaultRoleCatalog.DELIVERY_OPERATOR);
    }

}
