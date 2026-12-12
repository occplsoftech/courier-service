package com.courier.modules.manifest.domain;

import java.util.Optional;
import java.util.UUID;

/**
 * Who to send a vendor-pickup OTP to: the vendor (a Pickup-Delivery Partner branch) collecting a manifest from our office.
 * The consuming module owns the interface, {@code modules/company} supplies the adapter (as {@link BranchDirectoryPort}).
 */
public interface VendorContactPort {

    record Contact(UUID userId, String name, String mobile) {
    }

    /** The branch's manager, else its oldest active user, that has a mobile number. Empty when none has one. */
    Optional<Contact> contactFor(UUID companyId, UUID vendorBranchId);

    /** The user works at (or manages) the branch. */
    boolean worksAt(UUID companyId, UUID userId, UUID branchId);
}
