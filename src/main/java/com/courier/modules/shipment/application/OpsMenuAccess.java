package com.courier.modules.shipment.application;

/**
 * {@code @PreAuthorize} suffixes that let a company-created role through an Operations check by its per-menu
 * {@code OPS_*} tick.
 *
 * <p>Each constant starts with {@code " or "} and is appended to a method's existing expression, which stays
 * byte-for-byte as it was: {@code @PreAuthorize(WRITERS + OpsMenuAccess.SEARCH_CANCEL)}. The added branch only opens
 * for a caller holding <em>no</em> built-in role ({@link com.courier.shared.security.CreatedRoles}): built-in roles
 * are seeded OPS_* codes too, and must keep exactly the access their old expression gave them.
 */
public final class OpsMenuAccess {

    /** Opens every suffix: true only for a caller whose roles are all company-created. */
    private static final String CREATED_ONLY =
            " or (T(com.courier.shared.security.CreatedRoles).onlyCreatedRoles(authentication) and ";

    /** Shipment list ({@code search}): every Operations menu that lists shipments — any OPS READ but the POD uploads. */
    public static final String SHIPMENT_LIST = CREATED_ONLY + "hasAnyAuthority('OPS_BOOKING_READ', 'OPS_BUSINESS_BOOKING_READ',"
            + " 'OPS_SHIPMENT_SEARCH_READ', 'OPS_TRACK_READ', 'OPS_LOADING_SHEET_READ', 'OPS_WEIGH_BOXES_READ',"
            + " 'OPS_THC_READ', 'OPS_IN_SCAN_READ', 'OPS_PENDING_DELIVERY_READ', 'OPS_DRS_READ', 'OPS_DELIVERY_READ',"
            + " 'OPS_UNDELIVERED_READ', 'OPS_RETURNS_READ', 'OPS_POD_REVIEW_READ'))";

    /** One shipment by id or tracking number (Shipment Search opens {@code /shipments/{id}}). */
    public static final String SHIPMENT_ONE = CREATED_ONLY + "hasAnyAuthority('OPS_SHIPMENT_SEARCH_READ', 'OPS_TRACK_READ', 'OPS_WEIGH_BOXES_READ',"
            + " 'OPS_POD_COMPANY_UPLOAD_READ', 'OPS_DELIVERY_READ', 'OPS_POD_REVIEW_READ'))";

    /** Book a shipment (and pay for it) from the Booking or Business Booking menu. */
    public static final String BOOK = CREATED_ONLY + "hasAnyAuthority('OPS_BOOKING_CREATE', 'OPS_BUSINESS_BOOKING_CREATE'))";

    /** Change a booked shipment from Shipment Search. */
    public static final String SEARCH_UPDATE = CREATED_ONLY + "hasAuthority('OPS_SHIPMENT_SEARCH_UPDATE'))";

    /** Cancel a shipment from Shipment Search. */
    public static final String SEARCH_CANCEL = CREATED_ONLY + "hasAuthority('OPS_SHIPMENT_SEARCH_CANCEL'))";

    /** Find a box by its label on Weigh Boxes. */
    public static final String BOX_READ = CREATED_ONLY + "hasAuthority('OPS_WEIGH_BOXES_READ'))";

    /** Weigh a box on Weigh Boxes. */
    public static final String BOX_WEIGH = CREATED_ONLY + "hasAuthority('OPS_WEIGH_BOXES_UPDATE'))";

    /** Approve or reject a POD on POD Review. */
    public static final String POD_APPROVE = CREATED_ONLY + "hasAuthority('OPS_POD_REVIEW_APPROVE'))";

    /** Upload a POD on POD Company Upload. */
    public static final String POD_COMPANY_UPLOAD = CREATED_ONLY + "hasAuthority('OPS_POD_COMPANY_UPLOAD_UPLOAD'))";

    /** Upload PODs on POD Bulk Upload. */
    public static final String POD_BULK_UPLOAD = CREATED_ONLY + "hasAuthority('OPS_POD_BULK_UPLOAD_UPLOAD'))";

    /** Deliver a shipment (with its POD) on Delivery. */
    public static final String DELIVER = CREATED_ONLY + "hasAuthority('OPS_DELIVERY_DELIVER'))";

    /** List or open a manifest on Loading Sheet, THC (dispatch) or In Scan (receive). */
    public static final String MANIFEST_READ =
            CREATED_ONLY + "hasAnyAuthority('OPS_LOADING_SHEET_READ', 'OPS_THC_READ', 'OPS_IN_SCAN_READ'))";

    /** Create a manifest (and attach its shipments) on Loading Sheet. */
    public static final String MANIFEST_CREATE = CREATED_ONLY + "hasAuthority('OPS_LOADING_SHEET_CREATE'))";

    /** Take a shipment off a manifest, on Loading Sheet or THC. */
    public static final String MANIFEST_EDIT =
            CREATED_ONLY + "hasAnyAuthority('OPS_LOADING_SHEET_UPDATE', 'OPS_THC_DISPATCH'))";

    /** Dispatch a manifest (its OTP and cost estimate too) on THC. */
    public static final String DISPATCH = CREATED_ONLY + "hasAuthority('OPS_THC_DISPATCH'))";

    /** Manual status override on THC. */
    public static final String OVERRIDE = CREATED_ONLY + "hasAuthority('OPS_THC_UPDATE'))";

    /** Receive shipments (and the in-scan photo) on In Scan. */
    public static final String IN_SCAN = CREATED_ONLY + "hasAuthority('OPS_IN_SCAN_RECEIVE'))";

    /** Assign shipments out for delivery on Pending Delivery or DRS. */
    public static final String ASSIGN_DRS =
            CREATED_ONLY + "hasAnyAuthority('OPS_PENDING_DELIVERY_ASSIGN', 'OPS_DRS_ASSIGN'))";

    /** The delivery boy's OTP on DRS. */
    public static final String DRS_OTP = CREATED_ONLY + "hasAuthority('OPS_DRS_ASSIGN'))";

    /** The Undelivered queue. */
    public static final String UNDELIVERED_READ = CREATED_ONLY + "hasAuthority('OPS_UNDELIVERED_READ'))";

    /** Start a return to the sender from the Undelivered queue. */
    public static final String UNDELIVERED_RETURN = CREATED_ONLY + "hasAuthority('OPS_UNDELIVERED_UPDATE'))";

    /** Hand a returned parcel back to its sender on Returns. */
    public static final String HAND_BACK = CREATED_ONLY + "hasAuthority('OPS_RETURNS_UPDATE'))";

    /** The driver / delivery-boy pickers ({@code GET /users}) on THC, Pending Delivery and DRS. */
    public static final String STAFF_PICKER =
            CREATED_ONLY + "hasAnyAuthority('OPS_THC_READ', 'OPS_PENDING_DELIVERY_READ', 'OPS_DRS_READ'))";

    private OpsMenuAccess() {
    }
}
