package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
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
 * Holds a created-role caller (no built-in role) to their own branch's shipments. It has no permission check of its own,
 * so another module's action (an e-way bill upload, a bus crossing) never also needs a read tick; no controller exposes
 * it. A no-op for every other caller.
 */
@Component
@RequiredArgsConstructor
public class ShipmentBranchGuard {

    private final ShipmentRepository shipments;
    private final UserLookupPort userLookup;

    /** "Shipment not found" unless the shipment touches the created-role caller's own branch. */
    @Transactional(readOnly = true)
    public void requireOwnBranchIfCreatedRole(UUID shipmentId) {
        AuthenticatedUser caller = SecurityUtils.getCurrentUser().orElse(null);
        if (caller == null || !CreatedRoles.onlyCreatedRoles(caller)) {
            return;
        }
        requireOwnBranch(caller, shipmentId);
    }

    /** The same, for a caller let in as the counter desk ({@link BookingDeskAccess}); anyone else passes with no lookup. */
    @Transactional(readOnly = true)
    public void requireOwnBranchIfBookingDesk(UUID shipmentId) {
        AuthenticatedUser caller = SecurityUtils.getCurrentUser().orElse(null);
        if (caller != null && BookingDeskAccess.deskOnly(caller)) {
            if (BookingDeskAccess.companyWideWhenUnplaced(caller)
                    && userLookup.branchOf(caller.userId(), CompanyContext.requireCompanyId()).isEmpty()) {
                return;
            }
            requireOwnBranch(caller, shipmentId);
        }
    }

    private void requireOwnBranch(AuthenticatedUser caller, UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        UUID own = userLookup.branchOf(caller.userId(), companyId).orElse(null);
        boolean ownBranch = own != null && shipmentId != null && shipments.findByIdWithinCompany(shipmentId, companyId)
                .map(s -> touches(s, own)).orElse(false);
        if (!ownBranch) {
            throw new ResourceNotFoundException("Shipment", shipmentId);
        }
    }

    /** The shipment is booked, delivered, held or next in line at {@code branchId}: what a branch's search shows. */
    public static boolean touches(Shipment s, UUID branchId) {
        return branchId.equals(s.getBookingBranchId()) || branchId.equals(s.getDeliveryBranchId())
                || branchId.equals(s.getCurrentLocationId()) || branchId.equals(s.getNextLocationId());
    }
}
