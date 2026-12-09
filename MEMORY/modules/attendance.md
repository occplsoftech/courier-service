# Attendance

In, Out and working days of company staff. Lives in `com.courier.modules.tracking`: a `duty_sessions` row is one In with
its Out, for office staff as well as for delivery people.

## Rules
- A day is the Indian date of the In. Shift 09:00 to 18:00 with no grace, weekly off Sunday: all per company
  (`attendance_settings`); `users.shift_start`, `users.shift_end` and `users.weekly_off` override each for one person
  (null = the company's; `weekly_off` '' = no weekly off). An end not after the start is the next day (night shift);
  start = end is refused.
- Early going: the day's last real Out before the shift end. Overtime: the last real Out after the shift end, or on a
  weekly off every hour worked. Neither without a real Out (still In, or closed automatically). Whole minutes, as late.
- Nobody is absent before `count_from` (existing companies: the day after V240 ran).
- An In without an Out is closed after 16 hours (`autoCloseExpired`, end reason AUTO) and shown as "Not marked out".
- An Out may arrive late. It names its session and the time it was pressed, so it can never end a newer session, and it
  corrects one that was closed automatically.
- In takes the server's time. A missing or refused location never blocks In or Out.
- Vendors (and their delivery people) and customers have no attendance (403). An admin acting as someone else cannot
  mark In or Out for them (`AuthenticatedUser.impersonated`).
- Everyone who marks In in the phone app is tracked until Out (every 60 s or 25 m, with a notification), and shows on
  the Staff Map. In from the website has no live position: the map shows them as "In on website".

## Who sees what
Everyone their own month (`GET /me/attendance`). ATTENDANCE_READ opens the staff list, report and Excel; only company-wide
roles see every branch, everyone else is held to their own branch or hub.

## Jobs
- `TripTotalsJob`: distance and waiting time, every 30 minutes, and at 02:20 IST again for the last 3 days, because
  phones send their points late.
- `PlaceNameJob`: address of a position that came without one, at most one lookup every 5 seconds (Nominatim's rule).

## Clients
- Website: `features/attendance` (button in the header, `/attendance`, `/reports/attendance`, cards in Settings and Edit User).
- App: `features/attendance`. Out works without internet and is sent later; In needs internet.
