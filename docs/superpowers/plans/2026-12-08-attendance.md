# Staff Attendance Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Every staff member marks In and Out in the app or on the website, sees their month, and managers get the two-sheet Excel report.

**Architecture:** `duty_sessions` becomes the one In/Out record for all staff. Pure classes hold the day rules and the distance rules; one service feeds the page, the month and the file from them. User facts come through a port implemented in `company.infrastructure`, as duty does now.

**Tech Stack:** Spring Boot 3 / Java 21 / Flyway / Apache POI; Angular; Flutter with Riverpod.

**Spec:** `docs/superpowers/specs/2026-12-08-attendance-design.md`

## Global Constraints
- `/api/v1/me/duty` without a body keeps working for the installed app.
- Days and times are Asia/Kolkata. Shift start 09:00 and weekly off SUNDAY until changed. No grace time.
- Only delivery people send locations during the day.
- Report: at most 31 days; 1,000 staff; no query per person.
- A vendor is a branch of type `PICKUP_DELIVERY_PARTNER`. Hubs are branches too, so a person's place is `branch_id`, else `hub_id`.

## Decisions made while planning
- Settings live in their own table `attendance_settings`, not in the very wide `company_settings`.
- The shift of one person has its own endpoint, so the user create/update requests do not change.
- No `hub_id` on the session: `branch_id` holds the person's place.
- Distance and waiting are refreshed by a job every 30 minutes, also today; reading never loads location points.
- Out may name its session, so a late Out can never close a newer In, and can correct a session closed after 16 hours.

## Review Focus
1. Out sent late, after a new In: the new session stays open (Task 1).
2. A day with one finished and one forgotten session: known hours are shown, Out is "-" (Task 2).
3. Someone disabled during the period: shown on the days they came, never as absent afterwards (Task 3).
4. Delivery person of a vendor: duty still works, not in the report (Tasks 1 and 3).
5. Location refused or the browser without location: In still works (Tasks 1, 5 and 6).

### Task 1: In and Out for all staff
**Files:** `V240__attendance.sql`; `tracking/domain/{DutySession,DutyUserPort}`; `tracking/application/{DutyService,DutyServiceImpl,DutyMark}`; `tracking/api/{MyDutyController,dto/DutyMarkRequest,dto/DutyResponse}`; `company/infrastructure/TrackingUserDirectory`; test `DutyServiceImplTest`.

**Produces:**
- `record DutyMark(UUID sessionId, Instant at, BigDecimal lat, BigDecimal lng, Integer accuracyM, String address, String source)`, `DutyMark.NONE`
- `DutySession start(DutyMark)`, `Optional<DutySession> end(DutyMark)`
- `DutyUserPort.LockedUser(UUID userId, UUID branchId, boolean vendor)`, where `branchId` is the person's place

**Tests:** office staff start without a branch; delivery person without a branch refused; vendor office login and customer refused; vendor's delivery person allowed; position and address stored, out-of-range position dropped; Out with a past time inside the session kept, before In or in the future replaced by now; Out naming another session leaves the open one alone; Out naming an auto-closed session corrects it.

### Task 2: Day rules and distance (pure)
**Files:** `tracking/application/{AttendanceCalculator,TripMeter}` and their tests.

**Produces:**
- `AttendanceCalculator.Rules(LocalTime shiftStart, Set<DayOfWeek> weeklyOff, LocalDate countFrom)`
- `AttendanceCalculator.Mark(UUID id, Instant in, Instant out, boolean auto, String inPlace, String outPlace, Integer distanceM, Integer waitingSeconds)`
- `AttendanceCalculator.Day(LocalDate date, Status status, List<Mark> marks, Instant firstIn, Instant lastOut, Long workedSeconds, Long lateSeconds, Integer waitingSeconds, Integer distanceM, boolean notMarkedOut)`; `Status {PRESENT, ABSENT, WEEKLY_OFF, NONE}`
- `static Day day(LocalDate date, LocalDate today, List<Mark> marks, Rules rules)`
- `TripMeter.Trip measure(List<TripMeter.Point> points)`; `Trip(int distanceM, int waitingSeconds)`

**Tests:** 10:30 In with a 09:00 shift is 1 h 30 m late; weekly off with and without In; today, future, before the first day; two sessions leave the break out; Review Focus 2; a session past midnight belongs to the day of its In. Trip: straight line, inexact point, impossible jump, standing still for 4 and for 10 minutes, a gap.

### Task 3: My month, report, settings
**Files:** `tracking/domain/{AttendanceSettings,AttendanceSettingsRepository,AttendanceStaffPort}`; `tracking/application/AttendanceService`; `tracking/api/{AttendanceController,MyAttendanceController,dto/*}`; `company/infrastructure/AttendanceStaffDirectory`; permission catalogue, role catalogue and their tests.

**Produces (JSON, all under `/api/v1`):**
- `GET /me/attendance?month=2026-12`: `{month, shiftStart, viaDuty, canSeeStaff, totals{present,absent,late,workedMinutes}, days[{date,status,in,out,workedMinutes,lateMinutes,notMarkedOut,marks[{in,out,inPlace,outPlace,notMarkedOut}]}]}`
- `GET /attendance?from&to&branchId&departmentId&search&page&size`: `{totals{present,absent,late,notMarkedOut}, rows[...], page, size, totalElements}`
- `GET|PUT /attendance/settings` `{shiftStart, weeklyOff[]}`; `GET|PUT /attendance/people/{userId}/shift` `{shiftStart}`; PUT for COMPANY_ADMIN only

**Tests:** manager limited to own place and 404 for another; admin all; over 31 days refused; Review Focus 3 and 4; today's list puts those not In first; own shift beats the company's.

### Task 4: Excel, totals job, addresses
**Files:** `tracking/application/{AttendanceExcel,TripTotalsJob,PlaceNameJob}`; `GeocodingPort.reverse` and its two implementations; tests.

**Tests:** both header rows equal the sample's, word for word; "9hrs 25m", "1hr 30m", "8hrs", "20m"; a person with two sessions has two detailed rows; same place asked once; a failed lookup is not repeated in the same process.

### Task 5: Website
**Files:** new worktree of courier-web; `features/attendance/{attendance.service,attendance.model,attendance-page,attendance-report,attendance-button}`; header, routes, navigation, settings page, user form; specs.

**Tests:** button text before and after In; In works when location is refused; delivery person is sent to the app; staff column only with `ATTENDANCE_READ`; download uses the chosen filters.

### Task 6: App
**Files:** new worktree from `feat/colourful-design`; `features/attendance/{data,application,presentation}`; `branch_header`, `router`, `app_drawer`, duty controller and repository.

**Tests:** button text; In without location; Out without internet is kept, sent later with its session and time; calendar colours; My staff only with the permission; vendors have no button.

### Task 7: All together
Run against a real MySQL with V240 applied; mark In and Out in the browser and on the emulator; download the file and compare it with the sample; 1,000 staff over 31 days timed; changelog and `MEMORY/modules/attendance.md`.
