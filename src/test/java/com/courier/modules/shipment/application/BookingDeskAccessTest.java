package com.courier.modules.shipment.application;

import com.courier.modules.crossing.application.CrossingServiceImpl;
import com.courier.modules.customer.application.CustomerAddressServiceImpl;
import com.courier.modules.customer.application.CustomerLogoService;
import com.courier.modules.customer.application.CustomerServiceImpl;
import com.courier.modules.ewaybill.application.EwayBillServiceImpl;
import com.courier.modules.shipment.application.command.UpdateShipmentCommand;
import com.courier.shared.security.Roles;
import com.courier.testsupport.PreAuthorizeProbe;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** The counter desk holds BOOKING_OPERATOR, never the old OPERATOR role most of these checks name. */
class BookingDeskAccessTest {

    private static final String DESK = "BOOKING_OPERATOR";

    /** Every guarded call ShipmentServiceImpl.create makes on another service. */
    static Stream<Arguments> bookingInnerCalls() {
        return Stream.of(
                Arguments.of(CustomerServiceImpl.class, "findOrCreateForBooking"),
                Arguments.of(CrossingServiceImpl.class, "createLegs"),
                Arguments.of(EwayBillServiceImpl.class, "generatePartAForShipment"),
                Arguments.of(EwayBillServiceImpl.class, "upsertForShipment"));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("bookingInnerCalls")
    @DisplayName("whoever may book a shipment gets through every step of the booking")
    void bookingStepsFollowTheBookingPermission(Class<?> type, String method) {
        for (String role : Set.of(DESK, Roles.DELIVERY_PERSON, Roles.DELIVERY_OPERATOR)) {
            assertThat(PreAuthorizeProbe.allows(type, method, Set.of(role), Set.of("SHIPMENT_CREATE"))).as(role).isTrue();
            assertThat(PreAuthorizeProbe.allows(type, method, Set.of(role), Set.of())).as(role).isFalse();
        }
    }

    static Stream<Arguments> deskCalls() {
        return Stream.of(
                Arguments.of(ShipmentServiceImpl.class, "editForm", "SHIPMENT_UPDATE"),
                Arguments.of(ShipmentServiceImpl.class, "changeBookingDate", "SHIPMENT_UPDATE"),
                Arguments.of(CrossingServiceImpl.class, "routeOf", "SHIPMENT_UPDATE"),
                Arguments.of(CrossingServiceImpl.class, "replaceLegs", "SHIPMENT_UPDATE"),
                Arguments.of(EwayBillServiceImpl.class, "generatePartAForShipment", "SHIPMENT_UPDATE"),
                Arguments.of(EwayBillServiceImpl.class, "upsertForShipment", "SHIPMENT_UPDATE"),
                Arguments.of(EwayBillServiceImpl.class, "upload", "SHIPMENT_UPLOAD"),
                Arguments.of(ShipmentServiceImpl.class, "uploadShipmentImage", "SHIPMENT_UPLOAD"),
                Arguments.of(ShipmentServiceImpl.class, "addDocument", "SHIPMENT_UPLOAD"),
                Arguments.of(CustomerServiceImpl.class, "create", "CUSTOMER_CREATE"),
                Arguments.of(CustomerServiceImpl.class, "update", "CUSTOMER_UPDATE"),
                Arguments.of(CustomerAddressServiceImpl.class, "create", "ADDRESS_CREATE"),
                Arguments.of(CustomerAddressServiceImpl.class, "update", "ADDRESS_UPDATE"));
    }

    @ParameterizedTest(name = "{1} needs {2}")
    @MethodSource("deskCalls")
    @DisplayName("a booking operator needs the permission; the permission alone opens nothing for a delivery boy")
    void deskNeedsRoleAndPermission(Class<?> type, String method, String permission) {
        assertThat(PreAuthorizeProbe.allows(type, method, Set.of(DESK), Set.of(permission))).isTrue();
        assertThat(PreAuthorizeProbe.allows(type, method, Set.of(DESK), Set.of())).isFalse();
        assertThat(PreAuthorizeProbe.allows(type, method, Set.of(Roles.DELIVERY_OPERATOR), Set.of(permission))).isFalse();
    }

    /** By exact signature: update also has an unguarded private overload, which the probe refuses to choose between. */
    @Test
    @DisplayName("a booking operator with SHIPMENT_UPDATE may save an edited shipment")
    void deskSavesAnEdit() throws NoSuchMethodException {
        String guard = ShipmentServiceImpl.class.getMethod("update", UUID.class, UpdateShipmentCommand.class)
                .getAnnotation(PreAuthorize.class).value();
        assertThat(PreAuthorizeProbe.allowsExpression(guard, Set.of(DESK), Set.of("SHIPMENT_UPDATE"))).isTrue();
        assertThat(PreAuthorizeProbe.allowsExpression(guard, Set.of(DESK), Set.of())).isFalse();
        assertThat(PreAuthorizeProbe.allowsExpression(guard, Set.of(Roles.DELIVERY_OPERATOR), Set.of("SHIPMENT_UPDATE"))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"inScan", "assignOutForDelivery", "addToDrs", "removeFromDrs", "transitionToDispatched",
            "overrideStatus", "undoDelivery", "returnToSender", "handBackToSender", "cancel", "markPodApproved"})
    @DisplayName("movement, delivery decisions and cancelling stay closed to the desk")
    void movementStaysClosed(String method) {
        Set<String> all = Set.of("SHIPMENT_CREATE", "SHIPMENT_UPDATE", "SHIPMENT_UPLOAD", "CUSTOMER_UPDATE");
        assertThat(PreAuthorizeProbe.allows(ShipmentServiceImpl.class, method, Set.of(DESK), all)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"upload", "remove"})
    void customerLogoStaysClosed(String method) {
        assertThat(PreAuthorizeProbe.allows(CustomerLogoService.class, method, Set.of(DESK), Set.of("CUSTOMER_UPDATE"))).isFalse();
    }
}
