package com.courier.modules.company.infrastructure;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchPincodeMappingRepository;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.customer.domain.HomeBranchLookupPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/** A business customer's home branch (13.2), from the company's branch to pincode mapping. No authorization: a system lookup. */
@Component
@RequiredArgsConstructor
public class CompanyHomeBranchLookup implements HomeBranchLookupPort {

    private final BranchPincodeMappingRepository mappings;
    private final BranchRepository branches;
    private final com.courier.modules.company.domain.CompanyUserRepository users;

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> branchServingPincode(UUID companyId, UUID pincodeId) {
        if (companyId == null || pincodeId == null) {
            return Optional.empty();
        }
        return mappings.findByCompanyIdAndPincodeId(companyId, pincodeId)
                .map(m -> m.getBranchId())
                .filter(id -> isActiveBranch(companyId, id));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isActiveBranch(UUID companyId, UUID branchId) {
        return branchId != null && branches.findByIdWithinCompany(branchId, companyId).filter(Branch::isActive).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> branchOfUser(UUID companyId, UUID userId) {
        if (companyId == null || userId == null) {
            return Optional.empty();
        }
        Optional<UUID> placed = users.findByIdWithinCompany(userId, companyId)
                .map(com.courier.modules.company.domain.User::getBranchId);
        if (placed.isPresent()) {
            return placed;
        }
        return branches.findFirstByCompanyIdAndManagerId(companyId, userId,
                org.springframework.data.domain.PageRequest.of(0, 1)).stream().findFirst().map(Branch::getId);
    }
}
