package com.courier.modules.manifest.application;

import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.manifest.domain.ManifestStatus;
import com.courier.modules.shipment.domain.UserLookupPort;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.CreatedRoles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Holds a created-role caller (no built-in role) to the manifests their branch may open. It has no permission check of
 * its own, so another module's action (the THC cost estimate) never also needs a read tick; no controller exposes it.
 * A no-op for every other caller.
 */
@Component
@RequiredArgsConstructor
public class ManifestBranchGuard {

    private final ManifestRepository manifests;
    private final UserLookupPort userLookup;

    /** "Manifest not found" unless the created-role caller's own branch may open it ({@link #visible}). */
    @Transactional(readOnly = true)
    public void requireVisibleIfCreatedRole(UUID manifestId) {
        AuthenticatedUser caller = SecurityUtils.getCurrentUser().orElse(null);
        if (caller == null || !CreatedRoles.onlyCreatedRoles(caller)) {
            return;
        }
        UUID companyId = CompanyContext.requireCompanyId();
        UUID own = userLookup.branchOf(caller.userId(), companyId).orElse(null);
        boolean ownBranch = own != null && manifestId != null && manifests.findByIdWithinCompany(manifestId, companyId)
                .map(m -> visible(m, own)).orElse(false);
        if (!ownBranch) {
            throw new ResourceNotFoundException("Manifest", manifestId);
        }
    }

    /** Booked at {@code branchId}, or addressed to it once on the road: what that branch's manifest search shows. */
    public static boolean visible(Manifest m, UUID branchId) {
        return branchId.equals(m.getBookingBranchId())
                || (branchId.equals(m.getDeliveryBranchId()) && m.getStatus() != ManifestStatus.CREATED);
    }
}
