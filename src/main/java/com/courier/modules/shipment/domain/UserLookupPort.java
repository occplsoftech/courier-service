package com.courier.modules.shipment.domain;

import java.util.Optional;
import java.util.UUID;

/**
 * What Shipment Booking needs to know about the user who booked a shipment — just a name
 * for the LR receipt's "Created By" line.
 *
 * <p>Shipment owns the interface; {@code modules/company} supplies the adapter — same seam
 * as {@link BranchLookupPort} and, per that port's own class comment, deliberately not a
 * reuse of {@code followup.domain.FollowUpDirectoryPort} or any other module's user port.
 *
 * <p>The company is passed explicitly on every call, never taken from the ambient
 * {@code CompanyContext} — a caller that forgot to bind one gets nothing rather than
 * another company's user.
 */
public interface UserLookupPort {

    /** Identity of one user, flattened to just what the receipt shows. */
    record UserRef(UUID userId, String fullName) {
    }

    /** The user, if it exists within this company. Empty for a foreign or unknown id. */
    Optional<UserRef> findUser(UUID userId, UUID companyId);

    /** Whether the user holds this company role code within this company. False for a foreign, unknown or null id. */
    boolean hasRole(UUID userId, UUID companyId, String roleCode);

    /** The user's own branch (not their hub); empty when none is set or the user is not in this company. Unlike
     *  {@code UserService.getById} this applies no "who may read users" check, so scoping a caller to their own
     *  branch does not need the user admin permission. */
    Optional<UUID> branchOf(UUID userId, UUID companyId);

    /** Where the user works: their branch, else their hub; empty when neither is set or the user is not found. */
    Optional<UUID> placeOf(UUID userId, UUID companyId);

    /** A driver or delivery boy as the dispatch and DRS steps need them: their shown name and mobile (may be blank). */
    record Contact(UUID userId, String name, String mobile) {
    }

    /** The user's name and mobile, when {@code callerId} may name them as a driver or delivery boy: the user is at the
     *  caller's own branch or hub, or is a delivery boy ticked for the caller's branch (the same placement rule
     *  {@code UserService.getById} holds a non-admin to). Empty for a foreign or unknown id, a user outside that
     *  placement, or a caller with neither branch nor hub. No "who may read users" permission is needed, so a
     *  created-role caller let in by an Operations menu tick can name a driver. */
    Optional<Contact> contactVisibleTo(UUID userId, UUID callerId, UUID companyId);
}
