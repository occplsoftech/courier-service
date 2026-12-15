package com.courier.modules.company.domain;

import java.util.Objects;

/**
 * Which company users a non-admin caller may see: someone at the caller's own branch or hub, or a delivery boy ticked
 * for the caller's branch (V265). Shared by {@code UserServiceImpl}'s read check and the shipment user lookup port, so a
 * created-role caller naming a driver or delivery boy is held to exactly the placement a built-in non-admin is.
 */
public final class UserPlacementRule {

    private UserPlacementRule() {
    }

    /** True when {@code user} is at {@code self}'s branch or hub, or is a delivery boy ticked for {@code self}'s branch. */
    public static boolean visibleTo(User self, User user, BranchAssignmentRepository branchAssignments) {
        if (self.getBranchId() != null && Objects.equals(self.getBranchId(), user.getBranchId())) {
            return true;
        }
        if (self.getHubId() != null && Objects.equals(self.getHubId(), user.getHubId())) {
            return true;
        }
        // A delivery boy ticked for the caller's branch (V265) can be put on that branch's DRS.
        return self.getBranchId() != null && branchAssignments.existsByCompanyIdAndMemberTypeAndMemberIdAndBranchId(
                user.getCompanyId(), BranchAssignmentMemberType.DELIVERY_BOY, user.getId(), self.getBranchId());
    }
}
