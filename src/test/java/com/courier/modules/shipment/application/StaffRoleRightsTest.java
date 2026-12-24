package com.courier.modules.shipment.application;

import com.courier.modules.company.application.RolePermissionServiceImpl;
import com.courier.modules.company.application.RoleServiceImpl;
import com.courier.modules.company.application.UserServiceImpl;
import com.courier.modules.customer.application.CustomerAddressServiceImpl;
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
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** A right ticked for Customer Service, a Branch Manager or a company-created role (e.g. CRM) opens what it names. */
class StaffRoleRightsTest {

    private static final String SERVICE = "CUSTOMER_SERVICE";
    private static final String CREATED = "CRM";

    static Stream<Arguments> rights() {
        return Stream.of(
                Arguments.of(SERVICE, ShipmentServiceImpl.class, "editForm", "SHIPMENT_UPDATE"),
                Arguments.of(SERVICE, ShipmentServiceImpl.class, "changeBookingDate", "SHIPMENT_UPDATE"),
                Arguments.of(SERVICE, ShipmentServiceImpl.class, "addDocument", "SHIPMENT_UPLOAD"),
                Arguments.of(SERVICE, ShipmentServiceImpl.class, "uploadShipmentImage", "SHIPMENT_UPLOAD"),
                Arguments.of(SERVICE, EwayBillServiceImpl.class, "upload", "SHIPMENT_UPLOAD"),
                Arguments.of(SERVICE, CustomerServiceImpl.class, "create", "CUSTOMER_CREATE"),
                Arguments.of(SERVICE, CustomerServiceImpl.class, "update", "CUSTOMER_UPDATE"),
                Arguments.of(SERVICE, CustomerServiceImpl.class, "deactivate", "CUSTOMER_DELETE"),
                Arguments.of(SERVICE, CustomerServiceImpl.class, "activate", "CUSTOMER_DELETE"),
                Arguments.of(SERVICE, CustomerAddressServiceImpl.class, "create", "ADDRESS_CREATE"),
                Arguments.of(SERVICE, ShipmentServiceImpl.class, "assignOutForDelivery", "SHIPMENT_ASSIGN"),
                Arguments.of(SERVICE, ShipmentServiceImpl.class, "requestDeliveryDispatchOtp", "SHIPMENT_ASSIGN"),
                Arguments.of(SERVICE, ShipmentServiceImpl.class, "verifyDeliveryDispatchOtp", "SHIPMENT_ASSIGN"),
                Arguments.of(SERVICE, UserServiceImpl.class, "search", "SHIPMENT_ASSIGN"),
                Arguments.of(SERVICE, UserServiceImpl.class, "searchDrivers", "DRIVER_READ"),
                Arguments.of(CREATED, ShipmentServiceImpl.class, "editForm", "SHIPMENT_UPDATE"),
                Arguments.of(CREATED, ShipmentServiceImpl.class, "addDocument", "SHIPMENT_UPLOAD"),
                Arguments.of(CREATED, UserServiceImpl.class, "search", "USER_READ"),
                Arguments.of(Roles.BRANCH_MANAGER, RoleServiceImpl.class, "search", "ROLE_READ"),
                Arguments.of(Roles.BRANCH_MANAGER, RoleServiceImpl.class, "getById", "ROLE_READ"),
                Arguments.of(Roles.BRANCH_MANAGER, RolePermissionServiceImpl.class, "listGrants", "ROLE_READ"),
                Arguments.of(Roles.BRANCH_MANAGER, RolePermissionServiceImpl.class, "listPermissions", "ROLE_READ"),
                Arguments.of(Roles.BRANCH_MANAGER, RolePermissionServiceImpl.class, "countByRoles", "ROLE_READ"),
                Arguments.of(Roles.BRANCH_MANAGER, RolePermissionServiceImpl.class, "resolveEffectiveCodes", "ROLE_READ"));
    }

    @ParameterizedTest(name = "{0}: {2} by {3}")
    @MethodSource("rights")
    @DisplayName("the right opens it, and only the right")
    void rightOpensIt(String role, Class<?> type, String method, String right) {
        assertThat(PreAuthorizeProbe.allows(type, method, Set.of(role), Set.of(right))).isTrue();
        assertThat(PreAuthorizeProbe.allows(type, method, Set.of(role), Set.of())).isFalse();
    }

    @Test
    @DisplayName("saving an edited shipment follows SHIPMENT_UPDATE")
    void savesAnEdit() throws NoSuchMethodException {
        String guard = ShipmentServiceImpl.class.getMethod("update", UUID.class, UpdateShipmentCommand.class)
                .getAnnotation(PreAuthorize.class).value();
        for (String role : Set.of(SERVICE, CREATED)) {
            assertThat(PreAuthorizeProbe.allowsExpression(guard, Set.of(role), Set.of("SHIPMENT_UPDATE"))).as(role).isTrue();
            assertThat(PreAuthorizeProbe.allowsExpression(guard, Set.of(role), Set.of())).as(role).isFalse();
        }
    }

    @Test
    @DisplayName("reading roles never lets a manager change them; a hub manager's SHIPMENT_ASSIGN opens no DRS")
    void nothingElseOpens() {
        for (String method : Set.of("create", "update", "activate", "deactivate", "delete")) {
            assertThat(PreAuthorizeProbe.allows(RoleServiceImpl.class, method, Set.of(Roles.BRANCH_MANAGER), Set.of("ROLE_READ"))).as(method).isFalse();
        }
        assertThat(PreAuthorizeProbe.allows(RolePermissionServiceImpl.class, "assign", Set.of(Roles.BRANCH_MANAGER), Set.of("ROLE_READ"))).isFalse();
        assertThat(PreAuthorizeProbe.allows(ShipmentServiceImpl.class, "assignOutForDelivery", Set.of(Roles.HUB_MANAGER), Set.of("SHIPMENT_ASSIGN"))).isFalse();
        assertThat(PreAuthorizeProbe.allows(ShipmentServiceImpl.class, "cancel", Set.of(SERVICE), Set.of("SHIPMENT_UPDATE", "SHIPMENT_ASSIGN"))).isFalse();
    }

    @Test
    @DisplayName("any company staff user tracks a shipment without a right; customers and the platform do not")
    void everyStaffUserTracks() {
        for (String method : Set.of("getById", "getByTrackingNumber")) {
            for (String role : Set.of(Roles.COMPANY_ADMIN, Roles.BRANCH_MANAGER, Roles.HUB_MANAGER, Roles.OPERATOR, Roles.DRIVER,
                    Roles.DELIVERY_PERSON, Roles.VIEWER, "ACCOUNTS", SERVICE, CREATED)) {
                assertThat(PreAuthorizeProbe.allows(ShipmentServiceImpl.class, method, Set.of(role), Set.of())).as("%s %s", method, role).isTrue();
            }
            for (String role : Set.of(Roles.CUSTOMER, Roles.SUPER_ADMIN, Roles.PLATFORM_ADMIN)) {
                assertThat(PreAuthorizeProbe.allows(ShipmentServiceImpl.class, method, Set.of(role), Set.of())).as("%s %s", method, role).isFalse();
            }
        }
        assertThat(PreAuthorizeProbe.allows(ShipmentServiceImpl.class, "search", Set.of(SERVICE), Set.of())).isFalse();
    }
}
