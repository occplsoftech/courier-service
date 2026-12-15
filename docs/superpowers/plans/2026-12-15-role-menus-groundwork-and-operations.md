# Role Menus — Groundwork + Operations Batch Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A company-created role sees exactly the Operations menus ticked for it (View), can use the actions ticked
(Create/Dispatch/Deliver…), only for its own branch; built-in roles unchanged.

**Architecture:** Each Operations menu gets its own permission module (`OPS_*`). Every access check — sidebar, route,
button, server `@PreAuthorize` — becomes **"today's rule OR the new per-menu code"**, so built-in roles keep passing on
today's rule and created roles pass only on ticks. Server branch scoping gets a "created-role-only caller" branch that
is always own-branch (never company-wide, never another branch).

**Tech Stack:** Spring Boot 3 / Spring Security method security / JPA / Flyway / MySQL 8.4; Angular (signals), vitest.

**Spec:** `docs/superpowers/specs/2026-12-15-role-menu-permissions-design.md` (courier-service).

**Deviation from spec §3 (decided here, tell the user):** the spec says remove the fixed `roles` lists and rely on
seeded grants. This plan keeps them and ORs the new code instead — built-in roles cannot lose anything even if a seed is
wrong. Seeding still runs so the Assign Permissions tree shows built-in roles' real access. Consequence: unticking a new
code on a *built-in* role does not hide the menu (use the existing per-role "Show" tick for that).

## Global Constraints

- Repos: courier-service worktree `cs-rolemenu` (branch `feat/role-menus-ops`), courier-web worktree `cw-rolemenu`
  (branch `feat/role-menus-ops`, `ln -s ../courier-web/node_modules node_modules`, remove the link before committing).
- Flyway: next free `V` at merge time (V270 today); check every open branch for clashes before merging.
- Commit trailer: `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Server changelog `MEMORY/CHANGELOG.md`, newest first.
- Created role = a role whose code is not built-in. Built-in codes = every `Roles.*` constant + every `DefaultRoleCatalog` code.
- Company-wide roles stay COMPANY_ADMIN, SUPER_ADMIN, PLATFORM_ADMIN (and FINANCE_USER where it already is).
- Only COMPANY_ADMIN may change any role's or user's ticks (spec §6).
- Merge order: server PR, then web PR; one dev restart; warn the user first.

## Review Focus

1. Created-role user with **no branch** opens Shipment Search / Loading Sheet → empty list, never company-wide. (Task 8)
2. Created-role user types **another branch's tracking number** in Track → "not found". (Task 8)
3. **Built-in role regression:** every changed `@PreAuthorize` admits exactly the same built-in roles as before when the
   user holds none of the new codes. (Tasks 6, 7 — probe tests)
4. Created role with View but **not** the action (e.g. `OPS_THC_READ` without `OPS_THC_DISPATCH`) → dispatch 403, page
   loads. (Tasks 6, 7, 10)
5. A built-in role whose legacy grant was **removed by the admin** (soft-deleted `role_permissions` row) does **not**
   receive the new code from the migration. (Task 5)

---

## Menu → module table (used by Tasks 4, 5, 9)

Roles: CA=COMPANY_ADMIN, BM=BRANCH_MANAGER, HM=HUB_MANAGER, BO=BOOKING_OPERATOR, DO=DELIVERY_OPERATOR, ACC=ACCOUNTS.
"Legacy" = the code a built-in role must already hold (live `role_permissions` row) to be seeded; `—` = seed every listed role.

| Menu id | Module | Actions (beyond READ) | Seed roles | Legacy |
|---|---|---|---|---|
| booking | OPS_BOOKING | CREATE | CA BM HM BO | SHIPMENT_CREATE |
| business-booking | OPS_BUSINESS_BOOKING | CREATE | CA BM HM BO | SHIPMENT_CREATE |
| shipment-search | OPS_SHIPMENT_SEARCH | UPDATE, CANCEL, EXPORT | CA BM HM BO DO ACC (UPDATE/CANCEL: CA BM BO) | SHIPMENT_READ (UPDATE: SHIPMENT_UPDATE, CANCEL: SHIPMENT_DELETE) |
| track | OPS_TRACK | — | CA BM HM BO DO ACC | SHIPMENT_READ |
| manifest | OPS_LOADING_SHEET | CREATE, UPDATE | CA BM HM BO | TRACKING_CREATE |
| weigh-boxes | OPS_WEIGH_BOXES | UPDATE | CA BM HM BO | MANIFEST_DISPATCH |
| dispatch | OPS_THC | DISPATCH, UPDATE (UPDATE: CA BM) | CA BM HM BO | MANIFEST_DISPATCH |
| receive | OPS_IN_SCAN | RECEIVE | CA BM HM DO | MANIFEST_RECEIVE |
| pending-delivery | OPS_PENDING_DELIVERY | ASSIGN | CA BM HM DO | DELIVERY_ASSIGN |
| out-for-delivery | OPS_DRS | ASSIGN | CA BM HM DO | DELIVERY_ASSIGN |
| delivery | OPS_DELIVERY | DELIVER | CA BM HM DO | DELIVERY_DELIVER |
| undelivered | OPS_UNDELIVERED | UPDATE | CA BM HM DO | DELIVERY_DELIVER |
| returns | OPS_RETURNS | UPDATE | CA BM HM DO | DELIVERY_DELIVER |
| pod-review | OPS_POD_REVIEW | APPROVE (APPROVE: CA) | CA BM | — |
| pod-company-upload | OPS_POD_COMPANY_UPLOAD | UPLOAD | CA | — |
| pod-bulk-upload | OPS_POD_BULK_UPLOAD | UPLOAD | CA | — |
| delivery-tracking | (existing DELIVERY_TRACKING) | — | no change | — |

Codes are `<MODULE>_<ACTION>` (e.g. `OPS_THC_DISPATCH`). 16 modules, 35 codes. CA always gets every code.

---

### Task 1: `CreatedRoles` — who is a created-role-only caller (server)

**Files:**
- Create: `src/main/java/com/courier/shared/security/CreatedRoles.java`
- Test: `src/test/java/com/courier/shared/security/CreatedRolesTest.java`

**Interfaces:**
- Produces: `CreatedRoles.BUILT_IN_ROLE_CODES : Set<String>`; `static boolean onlyCreatedRoles(AuthenticatedUser caller)`
  — true when the caller holds at least one role and none of them is built-in.

- [ ] **Step 1: Failing tests** `onlyCreatedRoles`: `{JYOTI_ROLE}` → true; `{JYOTI_ROLE, BRANCH_MANAGER}` → false;
  `{BOOKING_OPERATOR}` → false; `{COMPANY_ADMIN}` → false; `{}` → false. Plus
  `assertThat(BUILT_IN_ROLE_CODES).containsAll(<every DefaultRoleCatalog definition code>)` and contains `SUPER_ADMIN`,
  `PLATFORM_ADMIN`, `OPERATOR`, `DRIVER`, `DELIVERY_PERSON`, `CUSTOMER`.
- [ ] **Step 2:** `mvn -q -o test -Dtest=CreatedRolesTest` → FAIL (class missing).
- [ ] **Step 3: Implement.** Build the set from `Roles` constants (reflection over `public static final String` fields
  is fine) unioned with `DefaultRoleCatalog` definition codes.
- [ ] **Step 4:** re-run → PASS.
- [ ] **Step 5: Commit** `feat(security): CreatedRoles — tell created-role callers from built-in ones`.

### Task 2: `PreAuthorizeProbe` test utility (server)

**Files:**
- Create: `src/test/java/com/courier/testsupport/PreAuthorizeProbe.java`
- Test: `src/test/java/com/courier/testsupport/PreAuthorizeProbeTest.java`

**Interfaces:**
- Produces: `static boolean allows(Class<?> type, String method, Set<String> roles, Set<String> authorities)` — evaluates
  the method's `@PreAuthorize` (falling back to the class-level one) with Spring's `DefaultMethodSecurityExpressionHandler`
  against a `TestingAuthenticationToken` carrying `ROLE_<r>` + authorities; throws if the method has overloads with
  different expressions or no annotation.

- [ ] **Step 1: Failing test** on a nested dummy class: `hasRole('A') or hasAuthority('X')` → `allows(..., {A}, {})` true,
  `({B}, {X})` true, `({B}, {})` false; class-level annotation picked up; `isAuthenticated()` → true.
- [ ] **Step 2:** run → FAIL. **Step 3:** implement. **Step 4:** run → PASS.
- [ ] **Step 5: Commit** `test: PreAuthorizeProbe evaluates @PreAuthorize without a Spring context`.

### Task 3: Only Company Admin edits ticks (server + web)

**Files:**
- Modify: `src/main/java/com/courier/modules/company/application/UserPermissionServiceImpl.java:58-59` (`WRITERS`)
- Test: `src/test/java/com/courier/modules/company/application/UserPermissionWritersTest.java`
- Modify (web): `src/app/features/user-permissions/user-permissions.ts` (save/tick controls), its spec

**Interfaces:** `UserPermissionServiceImpl.WRITERS` = `hasRole('COMPANY_ADMIN')`. Readers unchanged.

- [ ] **Step 1: Failing test** with `PreAuthorizeProbe`: the write method(s) guarded by `WRITERS` → BM false, CA true.
- [ ] **Step 2:** FAIL. **Step 3:** change `WRITERS`. **Step 4:** PASS.
- [ ] **Step 5 (web): failing spec** — signed in as BRANCH_MANAGER the page renders checkboxes disabled and no Save
  button; as COMPANY_ADMIN enabled. Implement with `auth.hasAnyRole(['COMPANY_ADMIN'])`. `npx ng test --watch=false` PASS.
- [ ] **Step 6: Commit** both repos: `feat(permissions): only a company admin changes a user's ticks`.

### Task 4: OPS_* modules in the catalog (server)

**Files:**
- Modify: `src/main/java/com/courier/modules/company/domain/PermissionModule.java` (16 entries, display order 300–315)
- Modify: `src/main/java/com/courier/modules/company/domain/DefaultPermissionCatalog.java` (matrix per table)
- Create: `src/main/java/com/courier/modules/company/domain/MenuPermissionSeeds.java`
- Modify: `src/main/java/com/courier/modules/company/domain/DefaultRoleCatalog.java` (apply seeds to definitions)
- Test: `DefaultPermissionCatalogTest` (count 315 → 350), `src/test/.../domain/MenuPermissionSeedsTest.java`

**Interfaces:**
- Produces: `record Seed(String code, Set<String> roles, String legacyCode /*nullable*/)`;
  `MenuPermissionSeeds.ALL : List<Seed>` (one per code in the table); `static boolean seeds(Seed s, String roleCode,
  Set<String> roleHolds)` = `s.roles().contains(roleCode) && (s.legacyCode()==null || roleHolds.contains(s.legacyCode()))`.
  Task 5's migration mirrors `ALL` exactly.

- [ ] **Step 1: Failing tests:** catalog size 350; `MenuPermissionSeeds.ALL` codes == the 35 catalog `OPS_*` codes;
  `definition("BOOKING_OPERATOR").permissions()` contains `OPS_BOOKING_READ`, not `OPS_IN_SCAN_READ`;
  `definition("DELIVERY_OPERATOR")` contains `OPS_DELIVERY_DELIVER`, not `OPS_BOOKING_CREATE`;
  `definition("BRANCH_MANAGER")` contains `OPS_POD_REVIEW_READ`, not `OPS_POD_REVIEW_APPROVE`, not `OPS_POD_BULK_UPLOAD_READ`;
  COMPANY_ADMIN contains all 35.
- [ ] **Step 2:** FAIL. **Step 3:** implement; `DefaultRoleCatalog` adds `s.code()` to each definition where
  `seeds(s, code, definitionPermissions)` (COMPANY_ADMIN already gets all via `ALL_PERMISSION_CODES`). **Step 4:** PASS.
- [ ] **Step 5: Commit** `feat(permissions): one permission module per Operations menu`.

### Task 5: Migration — permissions, seeds, menu rows (server)

**Files:**
- Create: `src/main/resources/db/migration/V270__operations_menu_permissions.sql`

- [ ] **Step 1:** Write it, idempotent, V213/V269 shapes:
  1. `INSERT … permissions` for the 35 codes (module, resource = menu id, action, display_order, `is_system_permission` TRUE).
  2. Per seed: `INSERT role_permissions … SELECT FROM company_roles r` where `r.role_code IN (<roles>)`, active, not
     deleted, and (legacy is null **or** `EXISTS (SELECT 1 FROM role_permissions lp WHERE lp.role_id=r.id AND
     lp.permission_code='<legacy>' AND lp.deleted=0)`), `NOT EXISTS` the new grant (any `deleted`). COMPANY_ADMIN: every code, no legacy condition.
  3. `UPDATE menu_items SET permission_module='<MODULE>' WHERE code='<menu id>' AND deleted=FALSE` for the 16 menus.
- [ ] **Step 2: Verify locally** on a throwaway MySQL (as for V268: scratchpad mysqld on 3307, app with local profile).
  After startup run: `SELECT COUNT(*) FROM permissions WHERE permission_code LIKE 'OPS\_%'` → 35; for the seeded
  company: BOOKING_OPERATOR has `OPS_BOOKING_READ`; soft-delete BO's `SHIPMENT_CREATE` row in a second company **before**
  migrating and confirm that company's BO does **not** get `OPS_BOOKING_READ` (Review Focus 5).
- [ ] **Step 3: Commit** `feat(permissions): V270 Operations menu permissions and seeds`.

### Task 6: Server checks — booking, search, track, boxes, POD (server)

**Files:** `ShipmentController.java`/`ShipmentServiceImpl.java` (`create` path, `search`, `getByTrackingNumber`, `getById`,
`cancel`, `changeBookingDate`, `uploadShipmentImage`), `ShipmentPaymentController.java` (order/confirm),
`EwayBillServiceImpl.java` (`upload`), `ShipmentBoxService.java` (`findByLabel`, `weigh`), `PodVerificationServiceImpl.java`
(`review`, `uploadByCompany`, `bulkUpload`, `verify`). New constants in
`src/main/java/com/courier/modules/shipment/application/OpsMenuAccess.java`.
- Test: `src/test/java/com/courier/modules/shipment/application/OpsMenuAccessTest.java` (probe-based)

**Interfaces:** `OpsMenuAccess` string constants (each `" or hasAnyAuthority(...)"` suffix):
`SHIPMENT_LIST` (search: every OPS `_READ` except POD uploads), `SHIPMENT_ONE` (getById/track: OPS_TRACK_READ,
OPS_WEIGH_BOXES_READ, OPS_POD_COMPANY_UPLOAD_READ, OPS_DELIVERY_READ, OPS_POD_REVIEW_READ), `BOOK` (OPS_BOOKING_CREATE,
OPS_BUSINESS_BOOKING_CREATE), `SEARCH_UPDATE`, `SEARCH_CANCEL`, `BOX_READ`, `BOX_WEIGH`, `POD_APPROVE`,
`POD_COMPANY_UPLOAD`, `POD_BULK_UPLOAD`, `DELIVER` (OPS_DELIVERY_DELIVER). Each `@PreAuthorize` becomes
`<existing expression> + OpsMenuAccess.X` — existing literal untouched.

- [ ] **Step 1: Failing probe tests**, one per method: (a) every built-in role in today's literal → true with no
  authorities, every built-in role not in it → false (regression, Review Focus 3); (b) `{JYOTI_ROLE}` + the matching
  new code → true; (c) `{JYOTI_ROLE}` + a sibling READ only (e.g. `OPS_BOOKING_READ` for `create`) → false (Review Focus 4).
- [ ] **Step 2:** FAIL. **Step 3:** edit annotations. **Step 4:** probe tests + `mvn -q -o test` PASS.
- [ ] **Step 5: Commit** `feat(operations): booking, search, track and POD accept their menu ticks`.

### Task 7: Server checks — manifests, movement, users picker (server)

**Files:** `ManifestServiceImpl.java` (`search`, `getById`, `create`, `removeShipment`, `dispatch`, `requestDispatchOtp`,
`verifyDispatchOtp`), `ForwardingManifestController.java`/`ManifestCostCheck` (`estimate`), `ShipmentServiceImpl.java`
(`overrideStatus`, `inScan`, `uploadInScanPhoto`, `assignOutForDelivery`, `requestDeliveryDispatchOtp`,
`verifyDeliveryDispatchOtp`, `markUndelivered`, `openUndelivered`, `returnToSender`, `handBackToSender`),
`UserServiceImpl.java` (`search` only). Constants added to `OpsMenuAccess`.

**Interfaces:** `MANIFEST_READ` (OPS_LOADING_SHEET_READ, OPS_THC_READ, OPS_IN_SCAN_READ), `MANIFEST_CREATE`
(OPS_LOADING_SHEET_CREATE), `MANIFEST_EDIT` (OPS_LOADING_SHEET_UPDATE, OPS_THC_DISPATCH), `DISPATCH` (OPS_THC_DISPATCH),
`OVERRIDE` (OPS_THC_UPDATE), `IN_SCAN` (OPS_IN_SCAN_RECEIVE), `ASSIGN_DRS` (OPS_PENDING_DELIVERY_ASSIGN, OPS_DRS_ASSIGN),
`DRS_OTP` (OPS_DRS_ASSIGN), `UNDELIVERED_READ`, `UNDELIVERED_RETURN`, `HAND_BACK`, `STAFF_PICKER` (OPS_THC_READ,
OPS_PENDING_DELIVERY_READ, OPS_DRS_READ — on `UserServiceImpl.search` only).

- [ ] **Steps 1–5:** same probe pattern as Task 6 (regression for built-ins, new code admits created role, sibling code
  does not). Commit `feat(operations): manifests and movement accept their menu ticks`.

### Task 8: Own-branch scope for created-role callers (server)

**Files:** `ShipmentServiceImpl.java` (`ownBranchScope` ~2234, `getById`/`getByTrackingNumber` ~2012, the write methods
of Task 7 plus `deliver`, `uploadShipmentImage`), `ManifestServiceImpl.java` (`ownBranchScope` ~214, `create` ~110,
`dispatch` ~281), `CustomerServiceImpl.java` (`restrictedToBranch` ~269).
- Tests: extend `ShipmentServiceImplTest`, `ManifestServiceImplTest`, `CustomerServiceImplTest`.

**Interfaces:**
- Consumes: `CreatedRoles.onlyCreatedRoles(caller)`.
- Produces (SSI, private): `void requireOwnBranchIfCreatedRole(Shipment s)` — when created-role-only: own branch null or
  none of booking/delivery/currentLocation/nextLocation == own → `ResourceNotFoundException("Shipment", id)`.
  Built-in callers: no change anywhere in this task.

- [ ] **Step 1: Failing tests** (all with caller roles `{JYOTI_ROLE}`):
  - search with own branch null → spec yields no rows (assert the predicate is a disjunction / repository called with an
    empty-result spec, following the existing test style) — Review Focus 1;
  - manifest search, own branch null → empty;
  - `getByTrackingNumber` of a shipment booked and delivered at other branches → `ResourceNotFoundException` — Review Focus 2;
  - `inScan` with `receivingBranchId` ≠ own → not found; `deliver` of another branch's shipment → not found;
  - `ManifestService.create` with `bookingBranchId` ≠ own → not found;
  - customers search, no placement → empty;
  - the same calls as `{BRANCH_MANAGER}` with branch null behave as today (regression).
- [ ] **Step 2:** FAIL. **Step 3:** implement (created-role branch only). **Step 4:** PASS + full `mvn -q -o test`.
- [ ] **Step 5: Commit** `feat(operations): created roles see and act on their own branch only`.

### Task 9: Web — `orPermissions` and Operations menus/routes

**Files:**
- Modify: `src/app/core/auth/permission.service.ts` (`AccessRequirement.orPermissions?: string[]`; `canAccess` returns
  true when any `orRoles` role **or** any `orPermissions` code is held)
- Modify: `src/app/core/guards/permission.guard.ts` (pass `data.orPermissions`)
- Modify: `src/app/core/navigation/navigation.model.ts` (`orPermission?: string`), `navigation.service.ts` (`canSee` passes it)
- Modify: `src/app/core/navigation/navigation.config.ts` — the 16 Operations leaves get `orPermission: '<MODULE>_READ'`;
  `delivery-tracking` gets `orPermission: 'DELIVERY_TRACKING_READ'`
- Modify: `src/app/app.routes.ts` — the 17 routes: `roleGuard` → `permissionGuard`, data
  `{ roles: <same list>, permissions: <same, if any>, orPermissions: ['<MODULE>_READ'] }`
- Test: `src/app/core/navigation/operations-menu-access.spec.ts`

- [ ] **Step 1: Failing spec:** user roles `['JYOTI_ROLE']`, permissions `['OPS_TRACK_READ']` → Operations group shows
  only "Track Shipment"; with no permissions → no Operations group; as `BOOKING_OPERATOR` holding `SHIPMENT_CREATE`
  (no OPS codes) → same leaves as on main (regression); `permissionGuard` admits `/track` for the first user, rejects `/shipments/new`.
- [ ] **Step 2:** FAIL. **Step 3:** implement. **Step 4:** `npx ng test --watch=false` + `npx ng build` PASS.
- [ ] **Step 5: Commit** `feat(navigation): Operations menus follow their per-menu ticks`.

### Task 10: Web — Operations buttons

**Files:** `features/shipment/shipment-list.ts` (`:128-130` create/update/delete), `features/shipment-movement/trip-hire-challan.ts`
(`:644` override), `features/shipment-movement/pod-review.ts` (`:220` canDecide), plus their specs.

- [ ] **Step 1: Failing specs:** `{JYOTI_ROLE}` with `OPS_SHIPMENT_SEARCH_READ` only → no cancel/booking-date buttons;
  plus `OPS_SHIPMENT_SEARCH_CANCEL` → cancel shown; THC override shown with `OPS_THC_UPDATE` (manual override enabled);
  POD decide shown with `OPS_POD_REVIEW_APPROVE`; built-in roles unchanged.
- [ ] **Step 2:** FAIL. **Step 3:** each check becomes `<existing> || perm.hasPermission('<code>')`. **Step 4:** PASS.
- [ ] **Step 5: Commit** `feat(operations): page buttons follow their action ticks`.

### Task 11: End-to-end on local, PRs

- [ ] **Step 1:** Local stack (throwaway MySQL 3307, ml-style launch entries): as company admin create role
  `OPS_TEST`, tick View on Track + Shipment Search and Dispatch on THC; create a user on it in branch A; sign in.
  Expect: Operations shows Track, Shipment Search, THC only; search lists branch A only; another branch's tracking
  number → not found; THC page loads, dispatch works for a branch-A manifest; booking URL → unauthorized.
  Sign in as a BOOKING_OPERATOR: menus identical to main.
- [ ] **Step 2:** Changelog entry; push both branches; open server PR then web PR (bodies list the deviation above).
- [ ] **Step 3:** Clean up local stack, launch entries, scratch files.
