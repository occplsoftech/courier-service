# Role menus driven by permission ticks — design

Date: 2026-12-15. Repos: courier-service (server, enforcement) and courier-web (sidebar, routes, buttons).

## Intent

A company admin creates a role (e.g. for jyoti), ticks the menus that role may use in Assign Permissions, and every
user on that role sees exactly those menus — and the pages behind them work. Today they do not: ticking a menu for a
created role does nothing, and users on such roles get missing menus or pages that open and then fail with errors.

## How it works today (why it fails)

- **Sidebar.** Of 161 menu leaves in `navigation.config.ts`, 151 carry a fixed `roles` list of built-in role codes
  (61 roles only, 90 roles + `permission`, where both must pass). A created role's code never appears in those lists,
  so its users never see those menus. The per-role "Show" tick (`/menu-visibility`) can only hide.
- **Routes.** 216 routes in `app.routes.ts` use `roleGuard` with fixed role lists; 52 role checks in 33 feature
  components decide buttons.
- **Server.** ~970 `@PreAuthorize` checks; almost all name fixed roles (`hasRole('COMPANY_ADMIN')`, `READERS`/`WRITERS`
  constants with `hasAnyRole(...)`). About 40 use `hasAuthority(<permission>)`.
- **Permissions exist but are mostly ignored.** `role_permissions` + user overrides resolve to permission codes that go
  into the access token (`TokenIssuer`, `resolveEffectivePermissions`). A created role starts with no permissions
  (`RoleServiceImpl.create`), which is already what we want.
- **Branch scope.** Where data is branch-limited, the pattern is "company-wide if COMPANY_ADMIN (or FINANCE_USER),
  otherwise own branch" (e.g. `FinanceBranchScope.companyWide/resolveBranch`). A created role falls into "own branch".

## Goals

1. A created role starts with **no menus**.
2. Ticking **View** on a menu for a role makes that menu visible to every user holding the role, and its page loads.
3. **Create / Edit / Delete** (and the module's extra actions already in the tree: Search, Export, Print…) control the
   matching buttons on the page, and the server enforces the same ticks.
4. A created role's user sees **only their own branch's data** on branch-scoped pages.
5. Built-in roles (Company Admin, Branch Manager, Booking Operator, …) keep exactly the menus and rights they have today.
6. Company Admin and Super Admin keep seeing everything.

## Non-goals

- Live update of a signed-in user's rights. Changes apply at next sign-in (or next token refresh, whichever the token
  flow already does). Possible later.
- Redesigning the Assign Permissions / User Permissions screens. Same tree, same columns.
- Company-wide data for created roles. Not offered in this version.
- Platform (Super Admin) menus — they stay role-based.

## Anti-goals (failure even if it "works")

- Any built-in role user losing a menu or an action they have today.
- A created-role user seeing another branch's shipments, money, customers or reports.
- A created-role user reaching data through the server that their ticks do not allow (menu hidden but API open).
- A page that shows in the sidebar but fails because one of its lookups (branches, pincodes, services…) is still
  role-locked.

## Constraints

- Flyway migrations, next free `V` number at merge time; idempotent like V213/V269.
- Merges restart dev; ship in batches, each merged server-first then web.
- `DefaultPermissionCatalogTest` counts permissions — update with each new module.
- Existing precedent to copy: `SENT_MESSAGE_READ` (V269, courier-service#330 / courier-web#264), `DELIVERY_TRACKING_READ`
  (V213).

## Approaches considered

- **A. Every menu is a permission (chosen).** Each menu leaf maps to one permission module; the sidebar and routes show
  a menu when the user holds its READ; each server check becomes "today's built-in roles **or** the permission". Built-in
  roles are untouched on the server; created roles work purely from ticks. Largest job (~970 server checks), done in
  batches by menu group. Chosen because it is the only option where the ticks are the single source of truth on both
  screen and server, and built-in roles stay safe during the rollout.
- **B. Map menus to server URL prefixes.** A filter lets a user call addresses owned by their menus. Faster, but many
  pages share addresses (branch lists, lookups, search); mistakes either block working pages or open data, and the map
  drifts as features are added. Rejected.
- **C. Created role based on a built-in role.** Pick a base role; ticks only hide. Smallest change, but contradicts
  goal 1 (new role would start with the base role's menus) and cannot grant menus beyond the base. Rejected.

## Design (decided)

### 1. Menu ↔ permission module

- **One permission module per menu** (designer's call, from "assign a menu to a role"): ticking one menu must never
  reveal other menus. Today many menus share a code (14 reports on `REPORT_READ`, 8 booking pages on `SHIPMENT_CREATE`,
  5 on `WALLET_READ`, 5 on `MASTER_DATA_READ`); each such menu gets its own module (e.g. `FINANCE_REPORT`,
  `VENDOR_AUDIT_REPORT`, `CASH_BOOKING`). Menus that are genuinely one page in two places may share. The catalog grows
  accordingly.
- Menus gated today by an action code (`SHIPMENT_CREATE`, `DELIVERY_DELIVER`, `MANIFEST_DISPATCH`, …) get their own
  module too, so the menu's View is its own `_READ`; the page's actions keep using the existing action codes or the new
  module's actions, builder's choice per page.
- Old shared codes stay (server checks already use them); the new per-menu codes are added alongside.
- `menu_items.permission_module` is filled for every such leaf (migration), so Assign Permissions / User Permissions
  show the action columns instead of "Shown by role".
- **View = `<MODULE>_READ`.** Create/Edit/Delete = `_CREATE/_UPDATE/_DELETE`; extra actions as the module defines.

### 2. Seeding so built-in roles lose nothing

- One migration per new module grants its codes to each built-in role (in every company) that today's role lists let
  see/use that menu or endpoint, mirroring the role list exactly. Because the codes are new and per menu, a built-in role
  gains nothing it does not have today (e.g. Branch Manager holding `REPORT_READ` does not gain Finance Reports, which
  gets its own code seeded only to the roles that see it now). Goal 5 means "exactly": no gain, no loss. COMPANY_ADMIN gets every new code (it already holds
  `ALL_PERMISSION_CODES` for new companies; existing companies need the grant rows).
- `DefaultRoleCatalog` gets the same grants for new companies.
- Grants deliberately removed earlier (soft-deleted rows) are left alone (same NOT EXISTS pattern as V213).

### 3. Sidebar and routes (courier-web)

- Visibility rule for company menus becomes **"user holds the menu's READ"**. The fixed `roles` list on company menus is
  removed (built-in roles see the same menus because of the seeding in §2). Company Admin: holds every code. Super
  Admin / platform menus keep `roles: PLATFORM`.
- Routes switch from `roleGuard` + role list to `permissionGuard` with the same READ code (plus `orRoles` for Super
  Admin where a page is shared with the platform, as in courier-web#264).
- Buttons: the 52 role checks in components become permission checks (`hasPermission('<MODULE>_CREATE')` etc.).
- The per-role "Show" tick keeps working as an extra hide (no change); it is no longer needed for created roles.

### 4. Server checks (courier-service)

- Each `@PreAuthorize` that guards a company page's endpoint becomes `<today's expression> or hasAuthority('<CODE>')`,
  with the code chosen by what the endpoint does (list/get → READ, create → CREATE, …). Built-in roles keep passing on
  the role half; created roles pass only on the permission half.
- **Shared lookups** a page needs to work (branch pickers, pincodes, services, customers search, etc.) must be reachable
  by a user who holds READ of any page that uses them. Each batch lists the lookups its pages call and opens them on
  "any of those pages' READ" (or `isAuthenticated()` for company users, where the lookup leaks nothing branch-private).
- `isAuthenticated()` checks stay as they are.

### 5. Branch scope

- Any role that is not company-wide (COMPANY_ADMIN, FINANCE_USER today) is own-branch. Each batch must check every
  scoping helper it touches: wherever scoping is written as "if BRANCH_MANAGER then own branch, else company-wide" (i.e.
  unknown roles fall through to company-wide), invert it to "if company-wide role then all, else own branch".
- Asking for another branch's record answers "not found", as `FinanceBranchScope.resolveBranch` already does.
- Designer's call: a created-role user with **no branch** sees branch-scoped pages empty with "You are not assigned to a
  branch" (never company-wide). A user tied to a **hub** is scoped by hub on hub-scoped pages, the same as a Hub Manager.

### 6. Who may set a role's ticks

- **Company Admin only** (decided by the product owner). Branch Managers keep `MENU_ASSIGN` today, which could only hide
  menus; once ticks grant access, editing ticks of any role (Assign Permissions, role permissions, menu visibility
  writes, user-level permission overrides) is restricted to COMPANY_ADMIN on the server and the screen is hidden from
  everyone else. Branch Managers may still read.

### 7. When changes apply

- Permission codes are read into the access token at issuance. A user sees tick changes after signing in again
  (or on the next refresh, if the refresh path re-resolves permissions — the builder confirms which and the UI hint on
  Assign Permissions says so).

## Rollout (batches)

Each batch = one server PR then one web PR, merged together, dev restarted once.

0. **Foundation.** Shared pieces only: the visibility rule and guard support in web, the catalog/seeding pattern, tests
   helpers, branch-scope helper fixes. No menu switches yet.

Each of batches 1–5 switches **only its own menus** (new modules, seeding, `menu_items`, server checks, web menu/route/
buttons) in one go, so a created role never sees a menu whose page still fails (anti-goal 4) — on dev or production.
Menus not yet switched keep today's behaviour (invisible to created roles).
1. **Operations** (booking, shipments, search/track, manifests, delivery, pickup).
2. **Finance** (wallet, payments, invoices, cash handover, expenses, billing).
3. **Masters** (branches, customers, pincodes, rates, vendors, co-loaders, delivery people).
4. **Reports & MIS.**
5. **Administration & communication** (users, roles, settings, templates, logs).

Order 1→5 is the builder's to adjust if dependencies (shared lookups) suggest otherwise.

## Testing (every batch)

- Integration tests with a created role in a test company:
  - no ticks → menu absent from `/menu-items` effective view, endpoints 403;
  - View ticked → list and detail load, own branch only; another branch's record → 404;
  - Create/Edit/Delete unticked → those endpoints 403; ticked → work.
- Built-in role regression: for each batch, every built-in role's access to the batch's endpoints is unchanged
  (parameterised test over role × endpoint, expected from today's role lists).
- Web: unit test that the sidebar for a user holding only `<MODULE>_READ` shows exactly that menu.
- Manual on dev: create a role, tick a few menus, sign in as a test user on that role.

## Left to the builder

- Exact module/action choice per roles-only menu (reuse vs new), documented in the batch PR.
- Grouping of endpoints into batches and the shared-lookup list per batch.
- Whether a module needs actions beyond READ for its page (follow what the page's buttons do).
- Wording of the "applies at next sign-in" hint.
