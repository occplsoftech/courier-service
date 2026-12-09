# Live Location of All Staff Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every company staff member who marks In in the phone app shares their position until Out, and the map shows them next to delivery people.

**Architecture:** The server's location intake and live list widen from `DELIVERY_PERSON` to "company staff with an open session" (the attendance rule). The app's existing duty tracker follows attendance In/Out for non-delivery staff. The website map gains a kind filter and staff rows.

**Tech Stack:** Spring Boot 3 / Java 21 (courier-service), Flutter + Riverpod 3 (courier-mobile-app), Angular 20 + Leaflet (courier-web).

**Spec:** `docs/superpowers/specs/2026-12-09-live-location-all-staff-design.md` (courier-service).

## Global Constraints

- Tracking only between In and Out; never with the app closed; no `ACCESS_BACKGROUND_LOCATION`.
- In and Out for non-delivery staff never fail because location is off or refused.
- Vendors, a vendor's delivery people, customers and platform logins: no tracking, not on the map (403 on intake).
- Map permission unchanged: `DELIVERY_TRACKING_READ`; company admin sees all, others own branch/hub only.
- Same sampling as delivery: 60 s or 25 m, foreground service notification.
- No database migration.
- Branches: `feat/live-location-all-staff` in each repo, from `origin/main`.

## Review Focus

1. Staff In on the website, then opens the app: the app must resume tracking that open session (not start a second one).
2. Staff refuses location at In: In is kept, the app says so, no points are sent, the map row says "not sharing".
3. Staff presses Out without internet: tracking stops at once and queued points are sent before the Out, as for delivery.
4. A manager with no branch: sees nobody (unchanged), not every head-office person.
5. Sign-out while In: tracking stops (the tracker is per user, as today).

---

### Task 1: Server — accept points from any company staff who is In

**Files:**
- Modify: `src/main/java/com/courier/modules/tracking/application/LocationServiceImpl.java` (`requireDeliveryPerson`)
- Modify: `src/main/java/com/courier/modules/tracking/api/MyLocationsController.java` (`@PreAuthorize`)
- Test: `src/test/java/com/courier/modules/tracking/application/LocationServiceImplTest.java`

**Interfaces:**
- Consumes: `AttendanceStaffPort.person(companyId, userId): Optional<Person>` (staff = present).
- Produces: `ingest(...)` works for staff; refusal message "Location is shared only by company staff."

- [ ] Test `staffWhoIsInSharesLocation`: caller with role BRANCH_STAFF, `person` present, open session → `IngestResult(accepted=1, dropped=0)`.
- [ ] Test `vendorOrCustomerCannotShare`: `person` empty → `ForbiddenException`.
- [ ] Keep test: no open session → `NOT_ON_DUTY`.
- [ ] Implement: delivery person passes as today; otherwise require `staffPort.person(...)` present. Controller `@PreAuthorize("isAuthenticated()")`.
- [ ] `mvn -o -q test -Dtest='Location*Test'` passes; commit.

### Task 2: Server — staff on the live list and route

**Files:**
- Modify: `.../tracking/application/DeliveryStaffQueryService.java`, `.../api/dto/LiveStaffResponse.java`
- Modify: `.../domain/DutySessionRepository.java` (open sessions of a company), `.../domain/LocationPointRepository.java` (latest point per user, batched)
- Modify: `.../domain/AttendanceStaffPort.java` + `company/infrastructure/AttendanceStaffDirectory.java` only if a field is missing (`designation`, `placeName` already there)
- Test: `.../application/DeliveryStaffQueryServiceTest.java`

**Interfaces:**
- Produces: `LiveStaffResponse` gains `String kind` (`DELIVERY` | `STAFF`), `String designation`, `String placeName`, `String inSource` (`APP` | `WEB` | null). Existing fields unchanged.
- `DutySessionRepository.findOpen(UUID companyId): List<DutySession>`.
- `LocationPointRepository.findLatestSince(UUID companyId, Collection<UUID> userIds, Instant since)` → latest point per user recorded at or after `since` (native, one query).

- [ ] Test `liveListsStaffWhoAreInButNotStaffWhoAreOut`: two non-delivery staff, one with open session → one STAFF row with `onDuty=true`, `inSource="APP"`, its last point; the Out one absent; delivery people unchanged.
- [ ] Test `managerSeesOnlyStaffOfOwnBranch` and `managerWithoutBranchSeesNobody`.
- [ ] Test `routeWorksForOfficeStaffWithoutPodPoints`.
- [ ] Implement: STAFF rows = open sessions of the company (branch filter: session's or person's place) joined with `staffPort.staff(...)`, minus delivery people; last point from one batched query since each session's start; counts zero, `currentDrsNumber` null. Route: allow any staff the caller may see (delivery person lookup first, else staff).
- [ ] `mvn -o -q test -Dtest='DeliveryStaff*Test,Location*Test,Attendance*Test'` passes; full `mvn -o test` passes; commit.

### Task 3: Server — docs

- [ ] `MEMORY/CHANGELOG.md` entry, `MEMORY/modules/attendance.md` ("Only delivery people are tracked" becomes "Everyone In in the app is tracked"); commit.

### Task 4: App — tracker follows attendance for staff

**Files:**
- Modify: `lib/features/duty/application/duty_controller.dart`
- Modify: `lib/features/attendance/application/attendance_controller.dart`
- Modify: `lib/features/duty/presentation/duty_disclosure_page.dart` (staff wording)
- Modify: `lib/features/attendance/presentation/attendance_page.dart` (notice before first In, message when not sharing)
- Modify: `docs/PLAY_STORE.md`, `docs/API_MAP.md`
- Test: `test/duty_test.dart`, `test/attendance_test.dart`

**Interfaces:**
- `DutyController.follow(DutyInfo duty): Future<bool>` — staff only: checks location service, permission (asks once), notification permission; true and `OnDuty` when sharing started, false (state `OffDuty`, nothing sent) otherwise. Does not call `/me/duty/start`.
- `DutyController.unfollow(): Future<void>` — stops at once, flushes the queue (Out is sent by attendance, not here).
- Tracker active for every signed-in user; for non-delivery users `_restore` treats 403/404 from `/me/duty` as `OffDuty`.
- `DutyDisclosurePage.show(context, {bool staff = false})`; acceptance kept in prefs `duty.notice.<userId>` for staff.
- Staff notification: title "In", text "Sharing your location with your branch" (delivery keeps "On duty").

- [ ] Test: staff marks In → `/me/duty/start` called once, then points are sent to `/me/locations`.
- [ ] Test: staff marks In with location refused → In kept, no `/me/locations`, page shows "In marked. Location is off, so your manager cannot see you on the map."
- [ ] Test: staff marks Out → points flushed before `/me/duty/end`, tracking stopped.
- [ ] Test: app starts with an open session (In from website) → tracking resumes, no second start.
- [ ] Test: first In shows the notice; second In does not.
- [ ] Delivery tests unchanged and passing.
- [ ] `flutter analyze --no-pub` clean, `flutter test --no-pub --timeout 60s` passes; commit.

### Task 5: Website — Staff Map

**Files:**
- Modify: `src/app/features/delivery-tracking/delivery-tracking.ts`, `delivery-tracking.model.ts`, `tracking-map.ts`, `delivery-tracking.spec.ts`
- Modify: `src/app/core/navigation/navigation.config.ts` and route title in `src/app/app.routes.ts` ("Staff Map")

**Interfaces:**
- `LiveStaff` gains `kind: 'DELIVERY' | 'STAFF'`, `designation: string | null`, `placeName: string | null`, `inSource: 'APP' | 'WEB' | null` (missing = DELIVERY, for an older server).
- `PinView` gains `kind`; office pins `#7c3aed`, delivery `#1a9d5a`, stale grey as today.

- [ ] Test: chips All / Delivery / Office filter the list and the pins.
- [ ] Test: STAFF row shows designation and "In since hh:mm", no DRS line.
- [ ] Test: STAFF row with `inSource='WEB'` and no point shows "In on website — no live location".
- [ ] Implement; title "Staff map", caption "Where your staff are now. Updates every 30 seconds."
- [ ] `npx tsc -p tsconfig.app.json --noEmit`, `npx ng build`, `npx ng test --watch=false` (the 8 known local failures only); commit.

### Task 6: Check end to end and raise PRs

- [ ] Local server on scratch MySQL, emulator: staff In → points arrive → website map shows them; Out stops.
- [ ] Push three branches, open PRs (server first in merge order).
