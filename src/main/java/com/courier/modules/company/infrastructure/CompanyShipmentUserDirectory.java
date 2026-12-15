package com.courier.modules.company.infrastructure;

import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.BranchAssignmentRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.company.domain.UserPlacementRule;
import com.courier.modules.company.domain.UserRoleRepository;
import com.courier.modules.shipment.domain.UserLookupPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Answers Shipment Booking's question about who booked a shipment, backed by the
 * {@code users} table. A separate bean from {@link FollowUpDirectory}/{@link TicketDirectory}
 * for the same "each consumer owns its own interface" reasoning
 * {@link CompanyShipmentBranchDirectory}'s own class comment gives.
 */
@Component
@RequiredArgsConstructor
public class CompanyShipmentUserDirectory implements UserLookupPort {

    private final CompanyUserRepository userRepository;
    private final UserRoleRepository userRoleRepository;
    private final BranchAssignmentRepository branchAssignments;

    @Override
    @Transactional(readOnly = true)
    public Optional<UserRef> findUser(UUID userId, UUID companyId) {
        if (userId == null || companyId == null) {
            return Optional.empty();
        }
        return userRepository.findByIdWithinCompany(userId, companyId).map(this::toRef);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> branchOf(UUID userId, UUID companyId) {
        if (userId == null || companyId == null) {
            return Optional.empty();
        }
        return userRepository.findByIdWithinCompany(userId, companyId).map(User::getBranchId);
    }

    @Override
    public Optional<UUID> placeOf(UUID userId, UUID companyId) {
        if (userId == null || companyId == null) {
            return Optional.empty();
        }
        return userRepository.findByIdWithinCompany(userId, companyId)
                .map(u -> u.getBranchId() != null ? u.getBranchId() : u.getHubId());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Contact> contactVisibleTo(UUID userId, UUID callerId, UUID companyId) {
        if (userId == null || callerId == null || companyId == null) {
            return Optional.empty();
        }
        Optional<User> self = userRepository.findByIdWithinCompany(callerId, companyId);
        if (self.isEmpty()) {
            return Optional.empty();
        }
        return userRepository.findByIdWithinCompany(userId, companyId)
                .filter(u -> UserPlacementRule.visibleTo(self.get(), u, branchAssignments))
                .map(u -> new Contact(u.getId(), u.effectiveDisplayName(), u.getMobile()));
    }

    /** Reads the role grants straight off {@code user_company_roles}, not through {@code UserService.listRoles}: that
     *  checks whether the caller may see the user, and a refusal would mark the caller's transaction rollback-only. */
    @Override
    @Transactional(readOnly = true)
    public boolean hasRole(UUID userId, UUID companyId, String roleCode) {
        if (userId == null || companyId == null || roleCode == null) {
            return false;
        }
        return userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(userId).stream()
                .anyMatch(r -> companyId.equals(r.getCompanyId()) && roleCode.equals(r.getRoleCode()));
    }

    private UserRef toRef(User user) {
        String fullName = user.getDisplayName() != null && !user.getDisplayName().isBlank()
                ? user.getDisplayName()
                : ((user.getFirstName() == null ? "" : user.getFirstName())
                        + " " + (user.getLastName() == null ? "" : user.getLastName())).trim();
        return new UserRef(user.getId(), fullName);
    }
}
