package com.courier.modules.company.infrastructure;

import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.DefaultRoleCatalog;
import com.courier.modules.company.domain.User;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.security.Roles;
import com.courier.modules.tracking.domain.DutyUserPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Answers duty tracking's user questions from the {@code users} table. */
@Component
@RequiredArgsConstructor
public class TrackingUserDirectory implements DutyUserPort {

    /**
     * Who counts as a rider on the Staff map: Delivery Person, and Delivery Operator too, because many companies
     * (and the user import's "delivery" type) give their riders that role.
     */
    static final List<String> RIDER_ROLES = List.of(Roles.DELIVERY_PERSON, DefaultRoleCatalog.DELIVERY_OPERATOR);

    private final CompanyUserRepository userRepository;
    private final BranchRepository branchRepository;

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> branchOfUser(UUID userId, UUID companyId) {
        if (userId == null || companyId == null) {
            return Optional.empty();
        }
        return userRepository.findByIdWithinCompany(userId, companyId).map(User::getBranchId);
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Optional<LockedUser> lockUser(UUID userId, UUID companyId) {
        if (userId == null || companyId == null) {
            return Optional.empty();
        }
        return userRepository.findByIdWithinCompanyForUpdate(userId, companyId)
                .map(u -> {
                    UUID place = u.getBranchId() != null ? u.getBranchId() : u.getHubId();
                    boolean vendor = place != null && branchRepository.findById(place)
                            .filter(b -> b.getBranchType() == BranchType.PICKUP_DELIVERY_PARTNER).isPresent();
                    return new LockedUser(u.getId(), place, vendor);
                });
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StaffUser> findDeliveryPerson(UUID userId, UUID companyId) {
        if (userId == null || companyId == null) {
            return Optional.empty();
        }
        // Same role rule as activeDeliveryPeople (company-role grant or legacy JWT role), so anyone on the map has a route.
        if (userRepository.countWithAnyRole(TimeOrderedUuid.toBytes(companyId), TimeOrderedUuid.toBytes(userId),
                RIDER_ROLES) == 0) {
            return Optional.empty();
        }
        return userRepository.findByIdWithinCompany(userId, companyId).map(TrackingUserDirectory::toStaff);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StaffUser> activeDeliveryPeople(UUID companyId, UUID branchId) {
        if (companyId == null) {
            return List.of();
        }
        List<UUID> ids = userRepository.findActiveIdsWithAnyRole(TimeOrderedUuid.toBytes(companyId),
                        branchId == null ? null : TimeOrderedUuid.toBytes(branchId), RIDER_ROLES)
                .stream().map(TimeOrderedUuid::fromBytes).toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        // The id query also matches a user who merely manages the branch; the live list is people placed at it.
        return userRepository.findAllByIdInWithinCompany(ids, companyId).stream()
                .filter(u -> branchId == null || branchId.equals(u.getBranchId()))
                .map(TrackingUserDirectory::toStaff)
                .sorted(Comparator.comparing(StaffUser::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private static StaffUser toStaff(User user) {
        String name = user.getDisplayName() != null && !user.getDisplayName().isBlank()
                ? user.getDisplayName()
                : ((user.getFirstName() == null ? "" : user.getFirstName())
                        + " " + (user.getLastName() == null ? "" : user.getLastName())).trim();
        return new StaffUser(user.getId(), name, user.getMobile(), user.getBranchId());
    }
}
