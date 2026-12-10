# Live location of all staff — design

Date: 2026-12-09. Repos: courier-service, courier-mobile-app, courier-web.

## Intent

Managers want to see where every staff member is during working hours, not only delivery people. Today only a
delivery person on duty shares their position; everyone else leaves just the place of their In and Out.

## Decided by the owner

- **Live tracking for everyone, all working day.** Not only a pin at the In place.
- **Approach A:** a staff member's In in the phone app starts the same location sharing delivery people already have;
  their Out stops it. Tracking follows In and Out, never the login.
- Rejected: tracking whenever someone is logged in (B: follows people home, against the DPDP Act's purpose limit) and
  background location with the app closed (C: "Allow all the time" is usually refused by Google Play for this use).

## Goals

1. Any company staff member who marks In in the phone app shares their position until Out, like a delivery person on
   duty: every 60 s or 25 m, foreground service with the permanent "Sharing your location" notification, works with the
   screen off, points queued without internet and sent later.
2. The Delivery People Map becomes the **Staff Map**: it lists delivery people as today plus every other staff member
   who is In, with their last position, and their route of any day in the last 30 days.
3. The same notice delivery people get before their first duty is shown to everyone before their first tracked In.

## Non-goals

- Tracking outside In and Out, or with the app closed (no background-location permission).
- Live tracking from the website: a browser cannot send positions all day.
- Changing what delivery people see or do.
- Geofences, alerts, or "out of area" warnings.

## Anti-goals (would make this a failure even if it works)

- Anyone tracked without having seen the notice, or after pressing Out.
- Attendance lost because location is off or refused: **In and Out must still work without location**, as today.
- A staff member able to see other people's positions without the permission that guards the map.

## How it works

### Server (courier-service, module tracking)

- `POST /api/v1/me/locations` accepts points from **any company staff member with an open session**, not only
  `DELIVERY_PERSON`. Vendors, their delivery people, customers and platform logins stay refused (the rule attendance
  already uses: `AttendanceStaffPort`). Everything else stays: batch size, duplicates, session start, 2-minute future
  tolerance, 30-day purge.
- The live list (`GET /api/v1/delivery-staff/live`, kept for the current website) returns:
  - every active delivery person, as today (on duty or not), with their DRS counts;
  - every other staff member **with an open session** (In now). Off staff are not listed.
  - each row gains `kind` (`DELIVERY` / `STAFF`), `designation`, `placeName`, and `inSource` (`APP` / `WEB`), so the
    map can tell "In on the website, no live position" from "In on the phone, no position yet".
- `GET .../{userId}/route` works for any staff member the caller may see, not only delivery people (POD points stay
  delivery-only, as only they capture POD).
- Who sees whom does not change: permission `DELIVERY_TRACKING_READ`; company admins see everyone, others only their
  own branch or hub. Head-office staff (no branch) are seen by company admins only.
- Distance and waiting time (`TripTotalsJob`) then fill in for every tracked session, so the Attendance Report's
  "Distance Travelled" column is filled for office staff too.
- No database change: `duty_sessions` and `location_points` already hold any user.

### App (courier-mobile-app)

- The location tracking (`DutyController`) runs for every staff login, not only delivery people. For a non-delivery
  person it follows attendance: Mark In starts sharing, Mark Out stops it, a reopened app resumes it while In.
- Before the first tracked In, the same notice screen (`DutyDisclosurePage`) with wording for staff: what is shared,
  only between In and Out, the notification, who sees it.
- **Location off or refused:** In still happens (attendance first); the app says "In marked. Location is off, so your
  manager cannot see you on the map." and offers to turn it on. Delivery people keep today's rule (no duty without
  location).
- Notification text: "In — sharing your location with your branch".

### Website (courier-web)

- Menu entry and page title: **Staff Map** (route unchanged, `/delivery-tracking`).
- Filter chips: All / Delivery / Office, and the existing branch filter. Default All.
- Office staff markers in a different colour from delivery people; the list shows designation and place.
- Someone In from the website only: a pin at the In place, marked "In on website — no live location".
- Route view works for office staff (no POD markers).

## Constraints

- Load: 1,000 tracked staff at one point a minute is about 17 points a second in batches, and about 18 million rows
  over the 30-day retention (about 1.8 GB). The point table, its indexes and the purge job already run in batches;
  no change, but watch the database size after release.
- Battery: one GPS fix a minute with the foreground service, as delivery people already run all day.
- Play Store: `docs/PLAY_STORE.md` must say location is collected from staff between In and Out (it currently says
  none is collected). Part of this work.
- Privacy (India DPDP Act 2023): notice before tracking, purpose (attendance and work), limited to working hours,
  30-day retention. The notice text is in the app; the company should also tell staff in writing.

## Calls I made (check these)

1. In is never blocked by missing location for office staff (attendance first); the map shows them as "not sharing".
2. Off staff are not on the map; only delivery people are listed when off duty, as today.
3. The page is renamed Staff Map; the route and permission keep their names, so nobody loses access.
4. The notice is shown once per person and phone, like today.

## Left to the builder

Names of the new fields and widgets, marker colours from the app's existing palette, and test layout, following each
repo's patterns.
