package com.courier.modules.company.infrastructure;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.manifest.domain.VendorContactPort;
import com.courier.shared.domain.TimeOrderedUuid;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Answers Manifest's vendor-pickup question: who at the vendor branch gets the OTP. */
@Component
@RequiredArgsConstructor
public class ManifestVendorContacts implements VendorContactPort {

    private final BranchRepository branches;
    private final CompanyUserRepository users;

    @Override
    @Transactional(readOnly = true)
    public Optional<Contact> contactFor(UUID companyId, UUID vendorBranchId) {
        if (companyId == null || vendorBranchId == null) return Optional.empty();
        // Active users at the branch (its manager included), the manager first.
        List<UUID> ids = new ArrayList<>(users.findActiveIdsAtBranch(TimeOrderedUuid.toBytes(companyId),
                TimeOrderedUuid.toBytes(vendorBranchId)).stream().map(TimeOrderedUuid::fromBytes).toList());
        branches.findByIdWithinCompany(vendorBranchId, companyId).map(Branch::getManagerId).filter(ids::remove)
                .ifPresent(m -> ids.add(0, m));
        for (UUID id : ids) {
            Optional<User> u = users.findByIdWithinCompany(id, companyId)
                    .filter(x -> x.getMobile() != null && !x.getMobile().isBlank());
            if (u.isPresent()) return Optional.of(new Contact(id, u.get().effectiveDisplayName(), u.get().getMobile().trim()));
        }
        return Optional.empty();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean worksAt(UUID companyId, UUID userId, UUID branchId) {
        if (companyId == null || userId == null || branchId == null) return false;
        return users.findActiveIdsAtBranch(TimeOrderedUuid.toBytes(companyId), TimeOrderedUuid.toBytes(branchId)).stream()
                .map(TimeOrderedUuid::fromBytes).anyMatch(userId::equals);
    }
}
