package com.courier.modules.shipment.application;

import com.courier.modules.pod.application.PodVerificationServiceImpl;
import com.courier.shared.security.Roles;
import com.courier.testsupport.PreAuthorizeProbe;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** A booking operator made on the Users screen holds BOOKING_OPERATOR only, not the old OPERATOR role. */
class BookingStaffDeliveryAccessTest {

    /** Every guarded call the app makes from "Mark delivered" to the closed delivery, inner calls included. */
    static Stream<Arguments> flow() {
        return Stream.of(
                Arguments.of(ShipmentServiceImpl.class, "takeForDelivery"),
                Arguments.of(PodVerificationServiceImpl.class, "verify"),
                Arguments.of(ShipmentServiceImpl.class, "uploadPodFile"),
                Arguments.of(ShipmentServiceImpl.class, "attachPodAsset"),
                Arguments.of(ShipmentServiceImpl.class, "addPodAttachment"),
                Arguments.of(ShipmentServiceImpl.class, "addProofPhoto"),
                Arguments.of(DeliveryCollectionService.class, "view"),
                Arguments.of(DeliveryCollectionService.class, "openQr"),
                Arguments.of(DeliveryCollectionService.class, "status"),
                Arguments.of(ShipmentServiceImpl.class, "markUndelivered"),
                Arguments.of(ShipmentServiceImpl.class, "deliver"));
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("flow")
    @DisplayName("admin, branch manager and booking operator may deliver from the app; accounts may not")
    void staffAllowed(Class<?> type, String method) {
        for (String role : Set.of(Roles.COMPANY_ADMIN, Roles.BRANCH_MANAGER, Roles.OPERATOR, "BOOKING_OPERATOR")) {
            assertThat(PreAuthorizeProbe.allows(type, method, Set.of(role), Set.of())).as(role).isTrue();
        }
        assertThat(PreAuthorizeProbe.allows(type, method, Set.of("ACCOUNTS"), Set.of())).isFalse();
    }

    @Test
    @DisplayName("a delivery boy cannot take a parcel from any status")
    void riderCannotTake() {
        for (String role : Set.of(Roles.DELIVERY_PERSON, Roles.DELIVERY_OPERATOR)) {
            assertThat(PreAuthorizeProbe.allows(ShipmentServiceImpl.class, "takeForDelivery", Set.of(role), Set.of())).isFalse();
        }
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"overrideStatus", "assignOutForDelivery", "inScan", "undoDelivery"})
    @DisplayName("a booking operator gains nothing outside this flow")
    void nothingElse(String method) {
        assertThat(PreAuthorizeProbe.allows(ShipmentServiceImpl.class, method, Set.of("BOOKING_OPERATOR"), Set.of())).isFalse();
    }
}
