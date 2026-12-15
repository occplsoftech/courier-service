package com.courier.modules.company.domain;

import java.util.List;
import java.util.Set;

import static com.courier.modules.company.domain.DefaultRoleCatalog.ACCOUNTS;
import static com.courier.modules.company.domain.DefaultRoleCatalog.BOOKING_OPERATOR;
import static com.courier.modules.company.domain.DefaultRoleCatalog.BRANCH_MANAGER;
import static com.courier.modules.company.domain.DefaultRoleCatalog.COMPANY_ADMIN;
import static com.courier.modules.company.domain.DefaultRoleCatalog.DELIVERY_OPERATOR;
import static com.courier.modules.company.domain.DefaultRoleCatalog.HUB_MANAGER;

/**
 * Which built-in roles start with each {@code OPS_*} (per-menu Operations) permission.
 *
 * <p>Rule: a built-in role R gets code C iff R is in C's {@code roles} and (C has no legacy code, or
 * R's definition already holds that legacy code). This keeps built-in access unchanged: a role only
 * receives a menu it could already reach through the older, coarser permissions. COMPANY_ADMIN gets
 * every catalogue code through {@code ALL_PERMISSION_CODES}, independent of this list.
 *
 * <p>The Flyway migration that backfills existing companies mirrors {@link #ALL} exactly.
 */
public final class MenuPermissionSeeds {

    /**
     * @param code       the {@code OPS_*} permission code
     * @param roles      built-in role codes eligible to start with it
     * @param legacyCode a code the role must already hold, or null for none
     */
    public record Seed(String code, Set<String> roles, String legacyCode) {
    }

    private static Seed seed(String code, Set<String> roles, String legacyCode) {
        return new Seed(code, roles, legacyCode);
    }

    /** One entry per {@code OPS_*} catalogue code. */
    public static final List<Seed> ALL = List.of(
            seed("OPS_BOOKING_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR), "SHIPMENT_CREATE"),
            seed("OPS_BOOKING_CREATE", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR), "SHIPMENT_CREATE"),
            seed("OPS_BUSINESS_BOOKING_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR), "SHIPMENT_CREATE"),
            seed("OPS_BUSINESS_BOOKING_CREATE", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR), "SHIPMENT_CREATE"),
            seed("OPS_SHIPMENT_SEARCH_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR, DELIVERY_OPERATOR, ACCOUNTS), "SHIPMENT_READ"),
            seed("OPS_SHIPMENT_SEARCH_UPDATE", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, BOOKING_OPERATOR), "SHIPMENT_UPDATE"),
            seed("OPS_SHIPMENT_SEARCH_CANCEL", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, BOOKING_OPERATOR), "SHIPMENT_DELETE"),
            seed("OPS_SHIPMENT_SEARCH_EXPORT", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR, DELIVERY_OPERATOR, ACCOUNTS), "SHIPMENT_READ"),
            seed("OPS_TRACK_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR, DELIVERY_OPERATOR, ACCOUNTS), "SHIPMENT_READ"),
            seed("OPS_LOADING_SHEET_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR), "TRACKING_CREATE"),
            seed("OPS_LOADING_SHEET_CREATE", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR), "TRACKING_CREATE"),
            seed("OPS_LOADING_SHEET_UPDATE", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR), "TRACKING_CREATE"),
            seed("OPS_WEIGH_BOXES_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR), "MANIFEST_DISPATCH"),
            seed("OPS_WEIGH_BOXES_UPDATE", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR), "MANIFEST_DISPATCH"),
            seed("OPS_THC_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR), "MANIFEST_DISPATCH"),
            seed("OPS_THC_DISPATCH", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, BOOKING_OPERATOR), "MANIFEST_DISPATCH"),
            seed("OPS_THC_UPDATE", Set.of(COMPANY_ADMIN, BRANCH_MANAGER), "MANIFEST_DISPATCH"),
            seed("OPS_IN_SCAN_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, DELIVERY_OPERATOR), "MANIFEST_RECEIVE"),
            seed("OPS_IN_SCAN_RECEIVE", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, DELIVERY_OPERATOR), "MANIFEST_RECEIVE"),
            seed("OPS_PENDING_DELIVERY_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, DELIVERY_OPERATOR), "DELIVERY_ASSIGN"),
            seed("OPS_PENDING_DELIVERY_ASSIGN", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, DELIVERY_OPERATOR), "DELIVERY_ASSIGN"),
            seed("OPS_DRS_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, DELIVERY_OPERATOR), "DELIVERY_ASSIGN"),
            seed("OPS_DRS_ASSIGN", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, DELIVERY_OPERATOR), "DELIVERY_ASSIGN"),
            seed("OPS_DELIVERY_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, DELIVERY_OPERATOR), "DELIVERY_DELIVER"),
            seed("OPS_DELIVERY_DELIVER", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, DELIVERY_OPERATOR), "DELIVERY_DELIVER"),
            seed("OPS_UNDELIVERED_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, DELIVERY_OPERATOR), "DELIVERY_DELIVER"),
            seed("OPS_UNDELIVERED_UPDATE", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, DELIVERY_OPERATOR), "DELIVERY_DELIVER"),
            seed("OPS_RETURNS_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, DELIVERY_OPERATOR), "DELIVERY_DELIVER"),
            seed("OPS_RETURNS_UPDATE", Set.of(COMPANY_ADMIN, BRANCH_MANAGER, HUB_MANAGER, DELIVERY_OPERATOR), "DELIVERY_DELIVER"),
            seed("OPS_POD_REVIEW_READ", Set.of(COMPANY_ADMIN, BRANCH_MANAGER), null),
            seed("OPS_POD_REVIEW_APPROVE", Set.of(COMPANY_ADMIN), null),
            seed("OPS_POD_COMPANY_UPLOAD_READ", Set.of(COMPANY_ADMIN), null),
            seed("OPS_POD_COMPANY_UPLOAD_UPLOAD", Set.of(COMPANY_ADMIN), null),
            seed("OPS_POD_BULK_UPLOAD_READ", Set.of(COMPANY_ADMIN), null),
            seed("OPS_POD_BULK_UPLOAD_UPLOAD", Set.of(COMPANY_ADMIN), null)
    );

    private MenuPermissionSeeds() {
    }

    /** @return whether built-in role {@code roleCode}, currently holding {@code roleHolds}, gets this seed */
    public static boolean seeds(Seed seed, String roleCode, Set<String> roleHolds) {
        return seed.roles().contains(roleCode)
                && (seed.legacyCode() == null || roleHolds.contains(seed.legacyCode()));
    }
}
