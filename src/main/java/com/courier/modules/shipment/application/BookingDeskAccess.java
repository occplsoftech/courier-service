package com.courier.modules.shipment.application;

import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.CreatedRoles;
import com.courier.shared.security.Roles;

/**
 * {@code @PreAuthorize} suffixes for the counter desk and Customer Service. A booking operator made on the Users screen holds
 * BOOKING_OPERATOR only, never the old OPERATOR role the older checks name, so those checks refused the very work the
 * role is for; Customer Service's rights were refused the same way. Appended to booking, correcting a booking and
 * registering a customer (and, for Customer Service, a DRS); in-scan, dispatch, override, undo and cancelling stay as they
 * were. Each asks for the permission too, so a company that
 * unticks it takes the action away.
 */
public final class BookingDeskAccess {

    private static final String CUSTOMER_SERVICE = "CUSTOMER_SERVICE";

    /** The steps inside a booking (customer, crossing legs, e-way bill): whoever may book gets through them all. */
    public static final String OR_MAY_BOOK = " or hasAuthority('SHIPMENT_CREATE')";

    private static final String DESK = " or (hasAnyRole('BOOKING_OPERATOR', 'CUSTOMER_SERVICE') and hasAuthority('";
    private static final String CREATED =
            " or (T(com.courier.shared.security.CreatedRoles).onlyCreatedRoles(authentication) and hasAuthority('";
    private static final String END = "'))";

    /** Correcting a shipment and adding its papers: also a company-created role (e.g. CRM) holding the right. */
    public static final String OR_DESK_EDIT = DESK + "SHIPMENT_UPDATE" + END + CREATED + "SHIPMENT_UPDATE" + END;
    public static final String OR_DESK_UPLOAD = DESK + "SHIPMENT_UPLOAD" + END + CREATED + "SHIPMENT_UPLOAD" + END;
    public static final String OR_DESK_CUSTOMER_CREATE = DESK + "CUSTOMER_CREATE" + END;
    public static final String OR_DESK_CUSTOMER_UPDATE = DESK + "CUSTOMER_UPDATE" + END;
    public static final String OR_DESK_ADDRESS_CREATE = DESK + "ADDRESS_CREATE" + END;
    public static final String OR_DESK_ADDRESS_UPDATE = DESK + "ADDRESS_UPDATE" + END;

    /** Customer Service's Delete: a customer is withdrawn (and can be brought back), never erased. */
    public static final String OR_SERVICE_CUSTOMER_DELETE = " or (hasRole('CUSTOMER_SERVICE') and hasAuthority('CUSTOMER_DELETE'))";
    /** Customer Service putting shipments on a delivery boy's DRS, only where the company ticked SHIPMENT_ASSIGN for it. */
    public static final String OR_SERVICE_ASSIGN = " or (hasRole('CUSTOMER_SERVICE') and hasAuthority('SHIPMENT_ASSIGN'))";

    private BookingDeskAccess() {
    }

    /** True for a caller let in by this class alone: not also an admin, a branch manager or the old operator. */
    public static boolean deskOnly(AuthenticatedUser caller) {
        return (caller.hasRole("BOOKING_OPERATOR") || caller.hasRole(CUSTOMER_SERVICE) || CreatedRoles.onlyCreatedRoles(caller))
                && !caller.hasRole(Roles.COMPANY_ADMIN) && !caller.hasRole(Roles.BRANCH_MANAGER) && !caller.hasRole(Roles.OPERATOR);
    }

    /**
     * Customer Service with no branch works from head office for every branch; any other desk or created-role caller with
     * no branch reaches no shipment.
     */
    public static boolean companyWideWhenUnplaced(AuthenticatedUser caller) {
        return caller.hasRole(CUSTOMER_SERVICE) && !caller.hasRole("BOOKING_OPERATOR");
    }
}
