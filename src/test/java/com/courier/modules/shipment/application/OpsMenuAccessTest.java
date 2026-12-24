package com.courier.modules.shipment.application;

import com.courier.modules.busdepot.application.BusCrossingServiceImpl;
import com.courier.modules.company.application.UserServiceImpl;
import com.courier.modules.company.domain.DefaultRoleCatalog;
import com.courier.modules.crossing.application.CrossingServiceImpl;
import com.courier.modules.customer.application.CustomerServiceImpl;
import com.courier.modules.ewaybill.application.EwayBillServiceImpl;
import com.courier.modules.manifest.application.ManifestServiceImpl;
import com.courier.modules.pod.application.PodVerificationServiceImpl;
import com.courier.modules.vendorbilling.costing.ManifestCostCheck;
import com.courier.shared.security.Roles;
import com.courier.testsupport.PreAuthorizeProbe;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Operations menu ticks on booking, search, track, boxes and POD: a created role is let in by the matching
 * {@code OPS_*} code, a sibling code does not let it in, and every built-in role gets exactly what the
 * original expression gave it.
 */
class OpsMenuAccessTest {

    private static final String CREATED = "JYOTI_ROLE";

    // The @PreAuthorize literals before the Operations menu ticks were appended, copied verbatim (constants resolved).
    private static final String ORIG_SHIPMENT_CREATE = "hasAuthority('SHIPMENT_CREATE')";
    private static final String ORIG_SHIPMENT_READ = "hasAuthority('SHIPMENT_READ')";
    private static final String ORIG_WRITERS = "hasAnyRole('COMPANY_ADMIN', 'BRANCH_MANAGER', 'OPERATOR')";
    private static final String ORIG_DELIVERY_WRITERS =
            "hasAnyRole('COMPANY_ADMIN', 'BRANCH_MANAGER', 'OPERATOR', 'DELIVERY_PERSON', 'DELIVERY_OPERATOR')"
            // Booking operators deliver from the app too (DeliveryAccess).
            + DeliveryAccess.OR_BOOKING_STAFF;
    private static final String ORIG_REVIEWERS = "hasRole('COMPANY_ADMIN')";
    private static final String ORIG_CROSSING_WRITERS =
            "hasAnyRole('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'OPERATOR')";
    private static final String ORIG_BUS_CROSSING_WRITE = "hasRole('COMPANY_ADMIN') or hasAuthority('SHIPMENT_CREATE')";
    private static final String ORIG_USER_READERS =
            "hasAnyRole('COMPANY_ADMIN', 'SUPER_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER') or hasAuthority('USER_READ')";
    private static final String ORIG_WEIGHERS = "hasAnyAuthority('SHIPMENT_UPDATE', 'MANIFEST_DISPATCH', 'HUB_IN_SCAN')";
    private static final String ORIG_MANIFEST_READ = "hasAuthority('MANIFEST_READ')";
    private static final String ORIG_MANIFEST_CREATE = "hasAuthority('MANIFEST_CREATE')";
    private static final String ORIG_MANIFEST_DISPATCH = "hasAuthority('MANIFEST_DISPATCH')";
    private static final String ORIG_OVERRIDE_WRITERS = "hasAnyRole('COMPANY_ADMIN', 'BRANCH_MANAGER')";

    /** Every OPS_* code of the menu table (16 modules, 35 codes). */
    private static final List<String> EVERY_OPS_CODE = List.of(
            "OPS_BOOKING_READ", "OPS_BOOKING_CREATE", "OPS_BUSINESS_BOOKING_READ", "OPS_BUSINESS_BOOKING_CREATE",
            "OPS_SHIPMENT_SEARCH_READ", "OPS_SHIPMENT_SEARCH_UPDATE", "OPS_SHIPMENT_SEARCH_CANCEL",
            "OPS_SHIPMENT_SEARCH_EXPORT", "OPS_TRACK_READ", "OPS_LOADING_SHEET_READ", "OPS_LOADING_SHEET_CREATE",
            "OPS_LOADING_SHEET_UPDATE", "OPS_WEIGH_BOXES_READ", "OPS_WEIGH_BOXES_UPDATE", "OPS_THC_READ",
            "OPS_THC_DISPATCH", "OPS_THC_UPDATE", "OPS_IN_SCAN_READ", "OPS_IN_SCAN_RECEIVE",
            "OPS_PENDING_DELIVERY_READ", "OPS_PENDING_DELIVERY_ASSIGN", "OPS_DRS_READ", "OPS_DRS_ASSIGN",
            "OPS_DELIVERY_READ", "OPS_DELIVERY_DELIVER", "OPS_UNDELIVERED_READ", "OPS_UNDELIVERED_UPDATE",
            "OPS_RETURNS_READ", "OPS_RETURNS_UPDATE", "OPS_POD_REVIEW_READ", "OPS_POD_REVIEW_APPROVE",
            "OPS_POD_COMPANY_UPLOAD_READ", "OPS_POD_COMPANY_UPLOAD_UPLOAD", "OPS_POD_BULK_UPLOAD_READ",
            "OPS_POD_BULK_UPLOAD_UPLOAD");

    private static final List<String> SHIPMENT_LIST_CODES = List.of(
            "OPS_BOOKING_READ", "OPS_BUSINESS_BOOKING_READ", "OPS_SHIPMENT_SEARCH_READ", "OPS_TRACK_READ",
            "OPS_LOADING_SHEET_READ", "OPS_WEIGH_BOXES_READ", "OPS_THC_READ", "OPS_IN_SCAN_READ",
            "OPS_PENDING_DELIVERY_READ", "OPS_DRS_READ", "OPS_DELIVERY_READ", "OPS_UNDELIVERED_READ",
            "OPS_RETURNS_READ", "OPS_POD_REVIEW_READ");
    private static final List<String> SHIPMENT_ONE_CODES = List.of(
            "OPS_SHIPMENT_SEARCH_READ", "OPS_TRACK_READ", "OPS_WEIGH_BOXES_READ", "OPS_POD_COMPANY_UPLOAD_READ", "OPS_DELIVERY_READ",
            "OPS_POD_REVIEW_READ");
    private static final List<String> BOOK_CODES = List.of("OPS_BOOKING_CREATE", "OPS_BUSINESS_BOOKING_CREATE");
    private static final List<String> POD_FILE_CODES =
            List.of("OPS_DELIVERY_DELIVER", "OPS_POD_COMPANY_UPLOAD_UPLOAD", "OPS_POD_BULK_UPLOAD_UPLOAD");
    private static final List<String> BOOK_OR_UPDATE_CODES =
            List.of("OPS_BOOKING_CREATE", "OPS_BUSINESS_BOOKING_CREATE", "OPS_SHIPMENT_SEARCH_UPDATE");
    // Task 7: manifests, movement and the staff picker.
    private static final List<String> MANIFEST_READ_CODES =
            List.of("OPS_LOADING_SHEET_READ", "OPS_THC_READ", "OPS_IN_SCAN_READ");
    private static final List<String> MANIFEST_READ_SIBLINGS =
            List.of("OPS_SHIPMENT_SEARCH_READ", "OPS_DRS_READ", "OPS_LOADING_SHEET_CREATE", "OPS_IN_SCAN_RECEIVE");
    private static final List<String> MANIFEST_CREATE_SIBLINGS =
            List.of("OPS_LOADING_SHEET_READ", "OPS_LOADING_SHEET_UPDATE", "OPS_THC_DISPATCH");
    private static final List<String> MANIFEST_EDIT_CODES = List.of("OPS_LOADING_SHEET_UPDATE", "OPS_THC_DISPATCH");
    private static final List<String> MANIFEST_EDIT_SIBLINGS =
            List.of("OPS_LOADING_SHEET_READ", "OPS_LOADING_SHEET_CREATE", "OPS_THC_READ", "OPS_THC_UPDATE");
    private static final List<String> DISPATCH_SIBLINGS =
            List.of("OPS_THC_READ", "OPS_THC_UPDATE", "OPS_LOADING_SHEET_UPDATE");
    private static final List<String> IN_SCAN_SIBLINGS = List.of("OPS_IN_SCAN_READ", "OPS_THC_DISPATCH");
    private static final List<String> ASSIGN_DRS_CODES = List.of("OPS_PENDING_DELIVERY_ASSIGN", "OPS_DRS_ASSIGN");
    private static final List<String> ASSIGN_DRS_SIBLINGS = List.of("OPS_PENDING_DELIVERY_READ", "OPS_DRS_READ");
    private static final List<String> DRS_OTP_SIBLINGS =
            List.of("OPS_DRS_READ", "OPS_PENDING_DELIVERY_ASSIGN", "OPS_PENDING_DELIVERY_READ");
    private static final List<String> STAFF_PICKER_CODES =
            List.of("OPS_THC_READ", "OPS_PENDING_DELIVERY_READ", "OPS_DRS_READ");
    private static final List<String> STAFF_PICKER_SIBLINGS =
            List.of("OPS_SHIPMENT_SEARCH_READ", "OPS_LOADING_SHEET_READ", "OPS_UNDELIVERED_READ", "OPS_DRS_ASSIGN");

    /**
     * @param admits   codes that each, alone, let a created role in
     * @param siblings codes that, alone, must not
     */
    record Case(Class<?> type, String method, String original, List<String> admits, List<String> siblings) {
        @Override
        public String toString() {
            return type.getSimpleName() + "." + method;
        }
    }

    static List<Case> cases() {
        return List.of(
                new Case(ShipmentServiceImpl.class, "create", ORIG_SHIPMENT_CREATE, BOOK_CODES,
                        List.of("OPS_BOOKING_READ", "OPS_BUSINESS_BOOKING_READ", "OPS_SHIPMENT_SEARCH_UPDATE")),
                new Case(ShipmentPaymentService.class, "openOrder", ORIG_SHIPMENT_CREATE, BOOK_CODES,
                        List.of("OPS_BOOKING_READ")),
                new Case(ShipmentPaymentService.class, "confirmCheckout", ORIG_SHIPMENT_CREATE, BOOK_CODES,
                        List.of("OPS_BOOKING_READ")),
                new Case(ShipmentServiceImpl.class, "search", ORIG_SHIPMENT_READ, SHIPMENT_LIST_CODES,
                        List.of("OPS_POD_COMPANY_UPLOAD_READ", "OPS_POD_BULK_UPLOAD_READ", "OPS_SHIPMENT_SEARCH_UPDATE")),
                // getById also serves BookingOnceService's idempotent replay, so the booking codes reach it too.
                new Case(ShipmentServiceImpl.class, "getById", ORIG_SHIPMENT_READ,
                        concat(SHIPMENT_ONE_CODES, BOOK_CODES),
                        List.of("OPS_BOOKING_READ", "OPS_POD_BULK_UPLOAD_READ")),
                new Case(ShipmentServiceImpl.class, "getByTrackingNumber", ORIG_SHIPMENT_READ, SHIPMENT_ONE_CODES,
                        List.of("OPS_BOOKING_READ", "OPS_POD_BULK_UPLOAD_READ", "OPS_BOOKING_CREATE")),
                // Fix: inner calls of the widened flows, and the booking payment QR.
                new Case(ShipmentPaymentService.class, "openQr", ORIG_SHIPMENT_CREATE, BOOK_CODES,
                        List.of("OPS_BOOKING_READ")),
                // The Booking page saves / clears an MSRTC shipment's bus crossing right after booking.
                new Case(BusCrossingServiceImpl.class, "setForShipment", ORIG_BUS_CROSSING_WRITE, BOOK_CODES,
                        List.of("OPS_BOOKING_READ", "OPS_SHIPMENT_SEARCH_UPDATE")),
                new Case(BusCrossingServiceImpl.class, "clearForShipment", ORIG_BUS_CROSSING_WRITE, BOOK_CODES,
                        List.of("OPS_BOOKING_READ", "OPS_SHIPMENT_SEARCH_UPDATE")),
                new Case(CustomerServiceImpl.class, "findOrCreateForBooking",
                        // The counter desk, let in since (BookingDeskAccess).
                        ORIG_WRITERS + BookingDeskAccess.OR_MAY_BOOK, BOOK_CODES,
                        List.of("OPS_BOOKING_READ", "OPS_SHIPMENT_SEARCH_UPDATE")),
                new Case(CrossingServiceImpl.class, "createLegs",
                        // The counter desk, let in since (BookingDeskAccess).
                        ORIG_CROSSING_WRITERS + BookingDeskAccess.OR_MAY_BOOK, BOOK_CODES,
                        List.of("OPS_BOOKING_READ", "OPS_SHIPMENT_SEARCH_UPDATE")),
                new Case(EwayBillServiceImpl.class, "generatePartAForShipment",
                        // The counter desk, let in since (BookingDeskAccess).
                        ORIG_WRITERS + BookingDeskAccess.OR_MAY_BOOK + BookingDeskAccess.OR_DESK_EDIT, BOOK_CODES,
                        List.of("OPS_BOOKING_READ", "OPS_SHIPMENT_SEARCH_UPDATE")),
                new Case(EwayBillServiceImpl.class, "upsertForShipment",
                        // The counter desk, let in since (BookingDeskAccess).
                        ORIG_WRITERS + BookingDeskAccess.OR_MAY_BOOK + BookingDeskAccess.OR_DESK_EDIT, BOOK_CODES,
                        List.of("OPS_BOOKING_READ", "OPS_SHIPMENT_SEARCH_UPDATE")),
                new Case(ShipmentServiceImpl.class, "uploadPodFile", ORIG_DELIVERY_WRITERS, POD_FILE_CODES,
                        List.of("OPS_DELIVERY_READ", "OPS_POD_REVIEW_APPROVE", "OPS_POD_COMPANY_UPLOAD_READ")),
                new Case(ShipmentServiceImpl.class, "attachPodAsset", ORIG_DELIVERY_WRITERS, POD_FILE_CODES,
                        List.of("OPS_DELIVERY_READ", "OPS_POD_REVIEW_APPROVE", "OPS_POD_BULK_UPLOAD_READ")),
                new Case(ShipmentServiceImpl.class, "markPodApproved", ORIG_WRITERS,
                        List.of("OPS_POD_REVIEW_APPROVE", "OPS_POD_COMPANY_UPLOAD_UPLOAD"),
                        List.of("OPS_POD_REVIEW_READ", "OPS_POD_BULK_UPLOAD_UPLOAD", "OPS_DELIVERY_DELIVER")),
                new Case(ShipmentServiceImpl.class, "markDeliveredForPod", ORIG_REVIEWERS,
                        List.of("OPS_POD_COMPANY_UPLOAD_UPLOAD"),
                        List.of("OPS_POD_COMPANY_UPLOAD_READ", "OPS_POD_BULK_UPLOAD_UPLOAD", "OPS_POD_REVIEW_APPROVE")),
                new Case(ShipmentServiceImpl.class, "cancel", ORIG_WRITERS, List.of("OPS_SHIPMENT_SEARCH_CANCEL"),
                        List.of("OPS_SHIPMENT_SEARCH_READ", "OPS_SHIPMENT_SEARCH_UPDATE")),
                new Case(ShipmentServiceImpl.class, "changeBookingDate",
                        // The counter desk, let in since (BookingDeskAccess).
                        ORIG_WRITERS + BookingDeskAccess.OR_DESK_EDIT,
                        List.of("OPS_SHIPMENT_SEARCH_UPDATE"),
                        List.of("OPS_SHIPMENT_SEARCH_READ", "OPS_SHIPMENT_SEARCH_CANCEL")),
                new Case(ShipmentServiceImpl.class, "uploadShipmentImage",
                        // The counter desk, let in since (BookingDeskAccess).
                        ORIG_WRITERS + BookingDeskAccess.OR_DESK_UPLOAD, BOOK_OR_UPDATE_CODES,
                        List.of("OPS_SHIPMENT_SEARCH_READ", "OPS_BOOKING_READ")),
                new Case(EwayBillServiceImpl.class, "upload",
                        // The counter desk, let in since (BookingDeskAccess).
                        ORIG_WRITERS + BookingDeskAccess.OR_DESK_UPLOAD, BOOK_OR_UPDATE_CODES,
                        List.of("OPS_SHIPMENT_SEARCH_READ", "OPS_BOOKING_READ")),
                new Case(ShipmentBoxService.class, "findByLabel", ORIG_SHIPMENT_READ, List.of("OPS_WEIGH_BOXES_READ"),
                        List.of("OPS_THC_READ", "OPS_SHIPMENT_SEARCH_READ")),
                new Case(ShipmentBoxService.class, "weigh", ORIG_WEIGHERS, List.of("OPS_WEIGH_BOXES_UPDATE"),
                        List.of("OPS_WEIGH_BOXES_READ")),
                new Case(PodVerificationServiceImpl.class, "review", ORIG_REVIEWERS, List.of("OPS_POD_REVIEW_APPROVE"),
                        List.of("OPS_POD_REVIEW_READ")),
                new Case(PodVerificationServiceImpl.class, "uploadByCompany", ORIG_REVIEWERS,
                        List.of("OPS_POD_COMPANY_UPLOAD_UPLOAD"),
                        List.of("OPS_POD_COMPANY_UPLOAD_READ", "OPS_POD_BULK_UPLOAD_UPLOAD")),
                new Case(PodVerificationServiceImpl.class, "bulkUpload", ORIG_REVIEWERS,
                        List.of("OPS_POD_BULK_UPLOAD_UPLOAD"),
                        List.of("OPS_POD_BULK_UPLOAD_READ", "OPS_POD_COMPANY_UPLOAD_UPLOAD")),
                new Case(PodVerificationServiceImpl.class, "verify", ORIG_DELIVERY_WRITERS,
                        List.of("OPS_DELIVERY_DELIVER"), List.of("OPS_DELIVERY_READ")),
                // ---- Task 7: Loading Sheet, THC (dispatch), In Scan, Pending Delivery, DRS, Undelivered, Returns.
                new Case(ManifestServiceImpl.class, "search", ORIG_MANIFEST_READ, MANIFEST_READ_CODES,
                        MANIFEST_READ_SIBLINGS),
                new Case(ManifestServiceImpl.class, "getById", ORIG_MANIFEST_READ, MANIFEST_READ_CODES,
                        MANIFEST_READ_SIBLINGS),
                new Case(ManifestServiceImpl.class, "create", ORIG_MANIFEST_CREATE, List.of("OPS_LOADING_SHEET_CREATE"),
                        MANIFEST_CREATE_SIBLINGS),
                // Inner calls of create.
                new Case(ShipmentServiceImpl.class, "attachToManifest", ORIG_WRITERS, List.of("OPS_LOADING_SHEET_CREATE"),
                        MANIFEST_CREATE_SIBLINGS),
                new Case(ShipmentServiceImpl.class, "requireFlowType", ORIG_WRITERS, List.of("OPS_LOADING_SHEET_CREATE"),
                        MANIFEST_CREATE_SIBLINGS),
                new Case(ManifestServiceImpl.class, "removeShipment", ORIG_WRITERS, MANIFEST_EDIT_CODES,
                        MANIFEST_EDIT_SIBLINGS),
                // Inner call of removeShipment.
                new Case(ShipmentServiceImpl.class, "detachFromManifest", ORIG_WRITERS, MANIFEST_EDIT_CODES,
                        MANIFEST_EDIT_SIBLINGS),
                new Case(ManifestServiceImpl.class, "dispatch", ORIG_MANIFEST_DISPATCH, List.of("OPS_THC_DISPATCH"),
                        DISPATCH_SIBLINGS),
                new Case(ManifestServiceImpl.class, "requestDispatchOtp", ORIG_MANIFEST_DISPATCH,
                        List.of("OPS_THC_DISPATCH"), DISPATCH_SIBLINGS),
                new Case(ManifestServiceImpl.class, "verifyDispatchOtp", ORIG_MANIFEST_DISPATCH,
                        List.of("OPS_THC_DISPATCH"), DISPATCH_SIBLINGS),
                new Case(ManifestCostCheck.class, "estimate", ORIG_MANIFEST_DISPATCH, List.of("OPS_THC_DISPATCH"),
                        DISPATCH_SIBLINGS),
                // Inner calls of dispatch.
                new Case(ShipmentServiceImpl.class, "transitionToDispatched", ORIG_WRITERS, List.of("OPS_THC_DISPATCH"),
                        DISPATCH_SIBLINGS),
                new Case(ShipmentServiceImpl.class, "markPickedUpForDirectDelivery", ORIG_WRITERS,
                        List.of("OPS_THC_DISPATCH"), DISPATCH_SIBLINGS),
                new Case(EwayBillServiceImpl.class, "triggerPartBForShipments", ORIG_WRITERS,
                        List.of("OPS_THC_DISPATCH"), DISPATCH_SIBLINGS),
                new Case(ShipmentServiceImpl.class, "overrideStatus", ORIG_OVERRIDE_WRITERS, List.of("OPS_THC_UPDATE"),
                        List.of("OPS_THC_READ", "OPS_THC_DISPATCH", "OPS_SHIPMENT_SEARCH_UPDATE")),
                new Case(ShipmentServiceImpl.class, "inScan", ORIG_WRITERS, List.of("OPS_IN_SCAN_RECEIVE"),
                        IN_SCAN_SIBLINGS),
                new Case(ShipmentServiceImpl.class, "uploadInScanPhoto", ORIG_WRITERS, List.of("OPS_IN_SCAN_RECEIVE"),
                        IN_SCAN_SIBLINGS),
                // Inner call of inScan.
                new Case(CrossingServiceImpl.class, "arriveAt", ORIG_CROSSING_WRITERS, List.of("OPS_IN_SCAN_RECEIVE"),
                        IN_SCAN_SIBLINGS),
                new Case(ShipmentServiceImpl.class, "assignOutForDelivery", ORIG_WRITERS, ASSIGN_DRS_CODES,
                        ASSIGN_DRS_SIBLINGS),
                new Case(ShipmentServiceImpl.class, "requestDeliveryDispatchOtp", ORIG_WRITERS, List.of("OPS_DRS_ASSIGN"),
                        DRS_OTP_SIBLINGS),
                new Case(ShipmentServiceImpl.class, "verifyDeliveryDispatchOtp", ORIG_WRITERS, List.of("OPS_DRS_ASSIGN"),
                        DRS_OTP_SIBLINGS),
                new Case(ShipmentServiceImpl.class, "markUndelivered", ORIG_DELIVERY_WRITERS,
                        List.of("OPS_DELIVERY_DELIVER"), List.of("OPS_DELIVERY_READ", "OPS_UNDELIVERED_UPDATE")),
                new Case(ShipmentServiceImpl.class, "deliver", ORIG_DELIVERY_WRITERS,
                        List.of("OPS_DELIVERY_DELIVER"),
                        List.of("OPS_DELIVERY_READ", "OPS_UNDELIVERED_UPDATE", "OPS_POD_COMPANY_UPLOAD_UPLOAD")),
                new Case(ShipmentServiceImpl.class, "openUndelivered", ORIG_WRITERS, List.of("OPS_UNDELIVERED_READ"),
                        List.of("OPS_RETURNS_READ", "OPS_DRS_READ", "OPS_UNDELIVERED_UPDATE")),
                new Case(ShipmentServiceImpl.class, "returnToSender", ORIG_WRITERS, List.of("OPS_UNDELIVERED_UPDATE"),
                        List.of("OPS_UNDELIVERED_READ", "OPS_RETURNS_UPDATE")),
                new Case(ShipmentServiceImpl.class, "handBackToSender", ORIG_WRITERS, List.of("OPS_RETURNS_UPDATE"),
                        List.of("OPS_RETURNS_READ", "OPS_UNDELIVERED_UPDATE")),
                // The driver / delivery-boy pickers (GET /users: search, then roleCounts for the same page).
                new Case(UserServiceImpl.class, "search", ORIG_USER_READERS, STAFF_PICKER_CODES, STAFF_PICKER_SIBLINGS),
                new Case(UserServiceImpl.class, "roleCounts", ORIG_USER_READERS, STAFF_PICKER_CODES,
                        STAFF_PICKER_SIBLINGS));
    }

    private static List<String> concat(List<String> a, List<String> b) {
        return java.util.stream.Stream.concat(a.stream(), b.stream()).toList();
    }

    /** Every built-in role, with every catalog permission it is seeded with, the new OPS_* codes included. */
    private static Map<String, Set<String>> builtInRoles() {
        Map<String, Set<String>> roles = new LinkedHashMap<>();
        for (Field f : Roles.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) && f.getType() == String.class
                    && !f.getName().startsWith("AUTH_") && !f.getName().equals("ROLE_PREFIX")) {
                try {
                    roles.put((String) f.get(null), Set.of());
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        for (DefaultRoleCatalog.RoleDefinition d : DefaultRoleCatalog.definitions()) {
            roles.put(d.code(), new LinkedHashSet<>(d.permissions()));
        }
        return roles;
    }

    @Test
    @DisplayName("every public suffix in OpsMenuAccess is gated on onlyCreatedRoles(authentication)")
    void everySuffixIsCreatedOnly() throws IllegalAccessException {
        int checked = 0;
        for (Field f : OpsMenuAccess.class.getDeclaredFields()) {
            int m = f.getModifiers();
            if (Modifier.isPublic(m) && Modifier.isStatic(m) && f.getType() == String.class) {
                assertThat((String) f.get(null)).as(f.getName())
                        .startsWith(" or (")
                        .contains("onlyCreatedRoles(authentication)");
                checked++;
            }
        }
        assertThat(checked).isPositive();
    }

    @Test
    @DisplayName("UserServiceImpl.getById is unchanged: built-ins as before, no OPS code lets a created role read users")
    void userGetByIdUnchanged() {
        builtInRoles().forEach((role, perms) -> {
            for (Set<String> authorities : List.of(Set.<String>of(), perms)) {
                assertThat(PreAuthorizeProbe.allows(UserServiceImpl.class, "getById", Set.of(role), authorities))
                        .as("%s with %s", role, authorities)
                        .isEqualTo(PreAuthorizeProbe.allowsExpression(ORIG_USER_READERS, Set.of(role), authorities));
            }
        });
        Set<String> everyOpsCode = new LinkedHashSet<>(EVERY_OPS_CODE);
        assertThat(PreAuthorizeProbe.allows(UserServiceImpl.class, "getById", Set.of(CREATED), everyOpsCode)).isFalse();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    @DisplayName("built-in roles: same answer as the original expression, with no permissions and with every seeded one")
    void builtInRolesUnchanged(Case c) {
        assertThat(builtInRoles()).containsKeys("SUPER_ADMIN", "OPERATOR", "DELIVERY_PERSON", "COMPANY_ADMIN");
        builtInRoles().forEach((role, perms) -> {
            for (Set<String> authorities : List.of(Set.<String>of(), perms)) {
                boolean expected = PreAuthorizeProbe.allowsExpression(c.original(), Set.of(role), authorities);
                boolean actual = PreAuthorizeProbe.allows(c.type(), c.method(), Set.of(role), authorities);
                assertThat(actual).as("%s as %s with %s", c, role, authorities).isEqualTo(expected);
            }
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    @DisplayName("a created role held next to a built-in role gains nothing from the menu codes")
    void createdRoleNextToBuiltInGainsNothing(Case c) {
        builtInRoles().forEach((role, perms) -> {
            Set<String> withCodes = new LinkedHashSet<>(perms);
            withCodes.addAll(c.admits());
            boolean expected = PreAuthorizeProbe.allowsExpression(c.original(), Set.of(role), withCodes);
            boolean actual = PreAuthorizeProbe.allows(c.type(), c.method(), Set.of(CREATED, role), withCodes);
            assertThat(actual).as("%s as {%s, %s} with %s", c, CREATED, role, withCodes).isEqualTo(expected);
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    @DisplayName("a created role with the matching menu code is let in")
    void createdRoleWithCodeAllowed(Case c) {
        for (String code : c.admits()) {
            assertThat(PreAuthorizeProbe.allows(c.type(), c.method(), Set.of(CREATED), Set.of(code)))
                    .as("%s with %s", c, code).isTrue();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    @DisplayName("a created role with only a sibling code, or nothing, is refused")
    void createdRoleWithSiblingRefused(Case c) {
        assertThat(PreAuthorizeProbe.allows(c.type(), c.method(), Set.of(CREATED), Set.of()))
                .as("%s with nothing", c).isFalse();
        for (String code : c.siblings()) {
            assertThat(PreAuthorizeProbe.allows(c.type(), c.method(), Set.of(CREATED), Set.of(code)))
                    .as("%s with %s", c, code).isFalse();
        }
    }
}
