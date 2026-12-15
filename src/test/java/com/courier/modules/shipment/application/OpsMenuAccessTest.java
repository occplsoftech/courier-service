package com.courier.modules.shipment.application;

import com.courier.modules.busdepot.application.BusCrossingServiceImpl;
import com.courier.modules.company.application.UserServiceImpl;
import com.courier.modules.company.domain.DefaultRoleCatalog;
import com.courier.modules.crossing.application.CrossingServiceImpl;
import com.courier.modules.customer.application.CustomerServiceImpl;
import com.courier.modules.ewaybill.application.EwayBillServiceImpl;
import com.courier.modules.pod.application.PodVerificationServiceImpl;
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
            "hasAnyRole('COMPANY_ADMIN', 'BRANCH_MANAGER', 'OPERATOR', 'DELIVERY_PERSON', 'DELIVERY_OPERATOR')";
    private static final String ORIG_REVIEWERS = "hasRole('COMPANY_ADMIN')";
    private static final String ORIG_CROSSING_WRITERS =
            "hasAnyRole('COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER', 'OPERATOR')";
    private static final String ORIG_BUS_CROSSING_WRITE = "hasRole('COMPANY_ADMIN') or hasAuthority('SHIPMENT_CREATE')";
    private static final String ORIG_USER_READERS =
            "hasAnyRole('COMPANY_ADMIN', 'SUPER_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER') or hasAuthority('USER_READ')";
    private static final String ORIG_WEIGHERS = "hasAnyAuthority('SHIPMENT_UPDATE', 'MANIFEST_DISPATCH', 'HUB_IN_SCAN')";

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
                new Case(CustomerServiceImpl.class, "findOrCreateForBooking", ORIG_WRITERS, BOOK_CODES,
                        List.of("OPS_BOOKING_READ", "OPS_SHIPMENT_SEARCH_UPDATE")),
                new Case(CrossingServiceImpl.class, "createLegs", ORIG_CROSSING_WRITERS, BOOK_CODES,
                        List.of("OPS_BOOKING_READ", "OPS_SHIPMENT_SEARCH_UPDATE")),
                new Case(EwayBillServiceImpl.class, "generatePartAForShipment", ORIG_WRITERS, BOOK_CODES,
                        List.of("OPS_BOOKING_READ", "OPS_SHIPMENT_SEARCH_UPDATE")),
                new Case(EwayBillServiceImpl.class, "upsertForShipment", ORIG_WRITERS, BOOK_CODES,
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
                new Case(ShipmentServiceImpl.class, "changeBookingDate", ORIG_WRITERS,
                        List.of("OPS_SHIPMENT_SEARCH_UPDATE"),
                        List.of("OPS_SHIPMENT_SEARCH_READ", "OPS_SHIPMENT_SEARCH_CANCEL")),
                new Case(ShipmentServiceImpl.class, "uploadShipmentImage", ORIG_WRITERS, BOOK_OR_UPDATE_CODES,
                        List.of("OPS_SHIPMENT_SEARCH_READ", "OPS_BOOKING_READ")),
                new Case(EwayBillServiceImpl.class, "upload", ORIG_WRITERS, BOOK_OR_UPDATE_CODES,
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
                        List.of("OPS_DELIVERY_DELIVER"), List.of("OPS_DELIVERY_READ")));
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
    @DisplayName("UserServiceImpl.getById is unchanged: built-ins as before, no OPS code lets a created role read users")
    void userGetByIdUnchanged() {
        builtInRoles().forEach((role, perms) -> {
            for (Set<String> authorities : List.of(Set.<String>of(), perms)) {
                assertThat(PreAuthorizeProbe.allows(UserServiceImpl.class, "getById", Set.of(role), authorities))
                        .as("%s with %s", role, authorities)
                        .isEqualTo(PreAuthorizeProbe.allowsExpression(ORIG_USER_READERS, Set.of(role), authorities));
            }
        });
        Set<String> everyOpsCode = new LinkedHashSet<>(SHIPMENT_LIST_CODES);
        everyOpsCode.addAll(SHIPMENT_ONE_CODES);
        everyOpsCode.addAll(BOOK_OR_UPDATE_CODES);
        everyOpsCode.addAll(POD_FILE_CODES);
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
