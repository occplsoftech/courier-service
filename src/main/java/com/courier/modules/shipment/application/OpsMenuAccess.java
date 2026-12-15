package com.courier.modules.shipment.application;

/**
 * {@code @PreAuthorize} suffixes that let a company-created role through an Operations check by its per-menu
 * {@code OPS_*} tick.
 *
 * <p>Each constant starts with {@code " or "} and is appended to a method's existing expression, which stays
 * byte-for-byte as it was: {@code @PreAuthorize(WRITERS + OpsMenuAccess.SEARCH_CANCEL)}. Built-in roles therefore keep
 * exactly the access they had; the suffix only adds callers holding the named code.
 */
public final class OpsMenuAccess {

    /** Shipment list ({@code search}): every Operations menu that lists shipments — any OPS READ but the POD uploads. */
    public static final String SHIPMENT_LIST = " or hasAnyAuthority('OPS_BOOKING_READ', 'OPS_BUSINESS_BOOKING_READ',"
            + " 'OPS_SHIPMENT_SEARCH_READ', 'OPS_TRACK_READ', 'OPS_LOADING_SHEET_READ', 'OPS_WEIGH_BOXES_READ',"
            + " 'OPS_THC_READ', 'OPS_IN_SCAN_READ', 'OPS_PENDING_DELIVERY_READ', 'OPS_DRS_READ', 'OPS_DELIVERY_READ',"
            + " 'OPS_UNDELIVERED_READ', 'OPS_RETURNS_READ', 'OPS_POD_REVIEW_READ')";

    /** One shipment by id or tracking number (Shipment Search opens {@code /shipments/{id}}). */
    public static final String SHIPMENT_ONE = " or hasAnyAuthority('OPS_SHIPMENT_SEARCH_READ', 'OPS_TRACK_READ', 'OPS_WEIGH_BOXES_READ',"
            + " 'OPS_POD_COMPANY_UPLOAD_READ', 'OPS_DELIVERY_READ', 'OPS_POD_REVIEW_READ')";

    /** Book a shipment (and pay for it) from the Booking or Business Booking menu. */
    public static final String BOOK = " or hasAnyAuthority('OPS_BOOKING_CREATE', 'OPS_BUSINESS_BOOKING_CREATE')";

    /** Change a booked shipment from Shipment Search. */
    public static final String SEARCH_UPDATE = " or hasAuthority('OPS_SHIPMENT_SEARCH_UPDATE')";

    /** Cancel a shipment from Shipment Search. */
    public static final String SEARCH_CANCEL = " or hasAuthority('OPS_SHIPMENT_SEARCH_CANCEL')";

    /** Find a box by its label on Weigh Boxes. */
    public static final String BOX_READ = " or hasAuthority('OPS_WEIGH_BOXES_READ')";

    /** Weigh a box on Weigh Boxes. */
    public static final String BOX_WEIGH = " or hasAuthority('OPS_WEIGH_BOXES_UPDATE')";

    /** Approve or reject a POD on POD Review. */
    public static final String POD_APPROVE = " or hasAuthority('OPS_POD_REVIEW_APPROVE')";

    /** Upload a POD on POD Company Upload. */
    public static final String POD_COMPANY_UPLOAD = " or hasAuthority('OPS_POD_COMPANY_UPLOAD_UPLOAD')";

    /** Upload PODs on POD Bulk Upload. */
    public static final String POD_BULK_UPLOAD = " or hasAuthority('OPS_POD_BULK_UPLOAD_UPLOAD')";

    /** Deliver a shipment (with its POD) on Delivery. */
    public static final String DELIVER = " or hasAuthority('OPS_DELIVERY_DELIVER')";

    private OpsMenuAccess() {
    }
}
