package com.courier.modules.tracking.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** What duty tracking needs to know about a user. This module owns the interface; {@code modules/company} supplies the adapter. */
public interface DutyUserPort {

    /** The branch this user is placed at ({@code users.branch_id}), if any. */
    Optional<UUID> branchOfUser(UUID userId, UUID companyId);

    /**
     * Locks the user's row (write lock held to the end of the caller's transaction) and returns where they are placed.
     * Empty if the user is unknown; a present-but-null branch is returned as {@code Optional.empty()} in
     * {@link LockedUser#branchId()}.
     */
    Optional<LockedUser> lockUser(UUID userId, UUID companyId);

    /** @param branchId the user's branch, else their hub; @param vendor whether that place is a pickup/delivery partner */
    record LockedUser(UUID userId, UUID branchId, boolean vendor) {
    }

    /** A delivery person as the live map shows them. */
    record StaffUser(UUID userId, String name, String mobile, UUID branchId) {
    }

    /** The user if they exist in the company and hold the DELIVERY_PERSON or DELIVERY_OPERATOR role (any status), else empty. */
    Optional<StaffUser> findDeliveryPerson(UUID userId, UUID companyId);

    /** Active DELIVERY_PERSON and DELIVERY_OPERATOR users of the company, placed at {@code branchId} when given (null = every branch), by name. */
    List<StaffUser> activeDeliveryPeople(UUID companyId, UUID branchId);
}
