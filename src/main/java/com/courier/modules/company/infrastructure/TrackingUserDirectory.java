package com.courier.modules.company.infrastructure;

import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.tracking.domain.DutyUserPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/** Answers duty tracking's user questions from the {@code users} table. */
@Component
@RequiredArgsConstructor
public class TrackingUserDirectory implements DutyUserPort {

    private final CompanyUserRepository userRepository;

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
                .map(u -> new LockedUser(u.getId(), u.getBranchId()));
    }
}
