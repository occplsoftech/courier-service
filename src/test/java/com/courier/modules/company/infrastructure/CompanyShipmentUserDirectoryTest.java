package com.courier.modules.company.infrastructure;

import com.courier.modules.company.domain.BranchAssignmentMemberType;
import com.courier.modules.company.domain.BranchAssignmentRepository;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.company.domain.UserRoleRepository;
import com.courier.modules.shipment.domain.UserLookupPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A created-role caller names a driver or delivery boy only from their own placement, as UserService.getById allows. */
class CompanyShipmentUserDirectoryTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID TARGET = UUID.randomUUID();
    private static final UUID PUNE = UUID.randomUUID();
    private static final UUID MUMBAI = UUID.randomUUID();
    private static final UUID HUB = UUID.randomUUID();

    private final CompanyUserRepository users = mock(CompanyUserRepository.class);
    private final BranchAssignmentRepository assignments = mock(BranchAssignmentRepository.class);
    private final CompanyShipmentUserDirectory directory =
            new CompanyShipmentUserDirectory(users, mock(UserRoleRepository.class), assignments);

    private void caller(UUID branch, UUID hub) {
        User self = User.builder().branchId(branch).hubId(hub).build();
        self.setId(CALLER);
        self.setCompanyId(COMPANY);
        when(users.findByIdWithinCompany(CALLER, COMPANY)).thenReturn(Optional.of(self));
    }

    private void target(UUID branch, UUID hub) {
        User u = User.builder().branchId(branch).hubId(hub).displayName("Ravi").mobile("9876543210").build();
        u.setId(TARGET);
        u.setCompanyId(COMPANY);
        when(users.findByIdWithinCompany(TARGET, COMPANY)).thenReturn(Optional.of(u));
    }

    @Test
    @DisplayName("a user at the caller's own branch is named with their mobile")
    void sameBranch() {
        caller(PUNE, null);
        target(PUNE, null);
        assertThat(directory.contactVisibleTo(TARGET, CALLER, COMPANY))
                .contains(new UserLookupPort.Contact(TARGET, "Ravi", "9876543210"));
    }

    @Test
    @DisplayName("a user at the caller's own hub is visible")
    void sameHub() {
        caller(null, HUB);
        target(MUMBAI, HUB);
        assertThat(directory.contactVisibleTo(TARGET, CALLER, COMPANY)).isPresent();
    }

    @Test
    @DisplayName("a delivery boy ticked for the caller's branch is visible though placed elsewhere")
    void tickedDeliveryBoy() {
        caller(PUNE, null);
        target(MUMBAI, null);
        when(assignments.existsByCompanyIdAndMemberTypeAndMemberIdAndBranchId(
                COMPANY, BranchAssignmentMemberType.DELIVERY_BOY, TARGET, PUNE)).thenReturn(true);
        assertThat(directory.contactVisibleTo(TARGET, CALLER, COMPANY)).isPresent();
    }

    @Test
    @DisplayName("a user at another branch is not visible")
    void otherBranch() {
        caller(PUNE, null);
        target(MUMBAI, null);
        assertThat(directory.contactVisibleTo(TARGET, CALLER, COMPANY)).isEmpty();
    }

    @Test
    @DisplayName("a caller with neither branch nor hub sees nobody")
    void callerWithoutPlacement() {
        caller(null, null);
        target(null, null);
        assertThat(directory.contactVisibleTo(TARGET, CALLER, COMPANY)).isEmpty();
    }

    @Test
    @DisplayName("unknown user, unknown caller or missing ids: empty")
    void unknowns() {
        caller(PUNE, null);
        when(users.findByIdWithinCompany(TARGET, COMPANY)).thenReturn(Optional.empty());
        assertThat(directory.contactVisibleTo(TARGET, CALLER, COMPANY)).isEmpty();
        assertThat(directory.contactVisibleTo(TARGET, UUID.randomUUID(), COMPANY)).isEmpty();
        assertThat(directory.contactVisibleTo(null, CALLER, COMPANY)).isEmpty();
        assertThat(directory.contactVisibleTo(TARGET, null, COMPANY)).isEmpty();
    }
}
