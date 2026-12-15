package com.courier.modules.company.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class MenuPermissionSeedsTest {

    private static Set<String> opsCatalogCodes() {
        return DefaultPermissionCatalog.matrix().entrySet().stream()
                .filter(e -> e.getKey().name().startsWith("OPS_"))
                .flatMap(e -> e.getValue().stream().map(a -> Permission.codeFor(e.getKey(), a)))
                .collect(Collectors.toSet());
    }

    private static Set<String> perms(String role) {
        return DefaultRoleCatalog.definitions().stream()
                .filter(d -> d.code().equals(role)).findFirst().orElseThrow().permissions();
    }

    @Test
    @DisplayName("the seeds cover exactly the 35 OPS_* catalog codes, once each")
    void seedsMatchCatalog() {
        assertThat(opsCatalogCodes()).hasSize(35);
        List<String> codes = MenuPermissionSeeds.ALL.stream().map(MenuPermissionSeeds.Seed::code).toList();
        assertThat(codes).doesNotHaveDuplicates();
        assertThat(codes).containsExactlyInAnyOrderElementsOf(opsCatalogCodes());
    }

    @Test
    @DisplayName("there are 16 OPS modules ordered 300-315")
    void sixteenModules() {
        List<PermissionModule> ops = List.of(PermissionModule.values()).stream()
                .filter(m -> m.name().startsWith("OPS_")).toList();
        assertThat(ops).hasSize(16);
        assertThat(ops.stream().map(PermissionModule::displayOrder).toList())
                .containsExactly(300, 301, 302, 303, 304, 305, 306, 307, 308, 309, 310, 311, 312, 313, 314, 315);
    }

    @Test
    @DisplayName("seeds(): role must be listed and hold the legacy code")
    void seedsRule() {
        var s = new MenuPermissionSeeds.Seed("X", Set.of("A"), "LEG");
        assertThat(MenuPermissionSeeds.seeds(s, "A", Set.of("LEG"))).isTrue();
        assertThat(MenuPermissionSeeds.seeds(s, "A", Set.of())).isFalse();
        assertThat(MenuPermissionSeeds.seeds(s, "B", Set.of("LEG"))).isFalse();
        var free = new MenuPermissionSeeds.Seed("Y", Set.of("A"), null);
        assertThat(MenuPermissionSeeds.seeds(free, "A", Set.of())).isTrue();
    }

    @Test
    void bookingOperatorGetsBookingNotInScan() {
        assertThat(perms("BOOKING_OPERATOR")).contains("OPS_BOOKING_READ", "OPS_BOOKING_CREATE")
                .doesNotContain("OPS_IN_SCAN_READ");
    }

    @Test
    void deliveryOperatorGetsDeliverNotBooking() {
        assertThat(perms("DELIVERY_OPERATOR")).contains("OPS_DELIVERY_DELIVER")
                .doesNotContain("OPS_BOOKING_CREATE");
    }

    @Test
    void branchManagerPodReviewReadOnly() {
        assertThat(perms("BRANCH_MANAGER")).contains("OPS_POD_REVIEW_READ")
                .doesNotContain("OPS_POD_REVIEW_APPROVE", "OPS_POD_BULK_UPLOAD_READ");
    }

    @Test
    void companyAdminGetsAll() {
        assertThat(perms("COMPANY_ADMIN")).containsAll(opsCatalogCodes());
    }

    @Test
    @DisplayName("per-action overrides: THC_UPDATE is CA/BM only; shipment cancel needs SHIPMENT_DELETE")
    void perActionOverrides() {
        assertThat(perms("BOOKING_OPERATOR")).contains("OPS_SHIPMENT_SEARCH_UPDATE")
                // BOOKING_OPERATOR never held MANIFEST_DISPATCH / SHIPMENT_DELETE, so no THC or cancel.
                .doesNotContain("OPS_THC_READ", "OPS_THC_UPDATE", "OPS_SHIPMENT_SEARCH_CANCEL");
        assertThat(perms("DELIVERY_OPERATOR")).doesNotContain("OPS_SHIPMENT_SEARCH_UPDATE");
        assertThat(perms("BRANCH_MANAGER")).contains("OPS_THC_DISPATCH", "OPS_THC_UPDATE", "OPS_SHIPMENT_SEARCH_CANCEL");
        assertThat(perms("HUB_MANAGER")).contains("OPS_THC_DISPATCH").doesNotContain("OPS_THC_UPDATE");
    }
}
