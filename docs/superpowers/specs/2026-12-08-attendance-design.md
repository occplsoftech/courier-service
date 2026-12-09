# Staff attendance: In and Out, my days, daily report

Covers courier-service, courier-web and courier-mobile-app.

## Intent
The owner wants every user to mark In and Out each working day, to see their own days, and to get the Daily Attendance
Report they receive today from another product (sample: GDA100, 04-Dec-2026) out of this system.

## Decided by the owner (2026-12-08)
- For viewing only. Salary is not calculated from it.
- People mark In and Out in the phone app and on the website.
- Home and the website dashboard get only a small button. It opens a separate Attendance page.

Everything else below is a proposal, confirmed by approving this document.

## Goals
- One button a day to come In, one to go Out, for every staff member.
- Each person sees their own month. Managers see their branch or hub, the company admin sees everyone.
- The Excel file has the sample's two sheets with the same columns in the same order.

## Non-goals
Salary, leave, holidays, half days, corrections or approvals, face photo, blocking In away from the office, shifts that
pass midnight.

## Must not happen
- Office staff being followed during the day. Only the place of In and of Out is saved for them.
- Delivery people having to press two buttons.
- Invented hours for someone who forgot to mark Out.
- The installed app version failing: `/me/duty` keeps working as it does now.

## Approaches
**Where people mark**
1. **App and website (chosen by the owner).** Covers office staff. A computer's location is less exact.
2. Phone app only: better location, but Android only and not usable without a branch.
3. Automatic at sign-in: people stay signed in for days, so the times would be wrong.

**How it is stored**
1. **Extend duty sessions (recommended).** `duty_sessions` was made to be kept as attendance. One record per In/Out for
   everyone, so duty and attendance cannot disagree.
2. A separate attendance table filled from duty: the same fact in two places.

## Rules
| Subject | Rule |
|---|---|
| Who | Company users. Not customers, vendor logins or platform staff. |
| Day | The Indian date of the In. |
| Several In/Out in a day | Allowed. In = first In, Out = last Out, hours = the sum of the sessions, without the breaks. |
| Present (P) | At least one In that day. |
| Absent (A) | A past working day without an In. Today without an In shows "-". |
| Weekly off (WO) | Company setting, Sunday at first. Not counted as absent. Someone who comes In is P. |
| Before someone joined | Not counted: days before the joining date, the creation of the account, or the release of this feature. |
| Late time | First In minus shift start, when positive. No grace time, as in the sample. Not counted on a weekly off. |
| Shift start | One company time, 09:00 at first (it fits most late times in the sample), and an optional time per user. |
| Forgot Out | Closed after 16 hours, as duty is now. Out and hours show "-", with "Not marked out". |
| Time | The server's clock. Out pressed without internet is sent later with the time it was pressed; the server accepts it only between the In and now. In needs internet. |
| Place | Asked for at In and Out. If refused or not found, In and Out still work and the place shows "-". |

A change of shift start or weekly off also changes how earlier days are shown, because late time is calculated when read.

## What people see
**The small button.** In the header of the app's Home and in the website's top bar. It shows "Mark In", or "In" with the
hours so far. It only opens the Attendance page, so nobody marks In or Out by accident. In the app, where the wallet
balance is also in the header, the button is an icon with a coloured dot.

**Attendance page, app and website**
- Today: a large Mark In button; after In, the hours so far, the time and place of In, late time, and Mark Out.
- My month: a calendar with a colour for present, late, absent and weekly off, and the totals, hours included. A day opens
  its In, Out and hours.
- My staff, only with `ATTENDANCE_READ`: today's present, late and not In yet, then the people, those not In first.

**Delivery people.** Start duty and End duty stay on their Home and count as In and Out. Their Attendance page shows the
same button under the name of duty. On the website they are told to use the app, because duty needs the phone's location.

**Website only**
- "Attendance report", opened from the Attendance page and the Reports menu: from and to date (at most 31 days), branch,
  department, name. Totals, a table, and "Download Excel".
- Shift start and weekly off in Settings; an optional shift start on the user form.

## Excel file
Title row with the company name, then the sample's header and columns, with filters. A row per person and day.

**Attendance:** as in the sample. "Sessions" is the number of Ins. "Employee Status" is the account's status.

**Detailed Report:** a row per In/Out, so a person with two has two rows. Login and logout are the day's first In and last
Out. Check-in and check-out are that row's own In and Out; "Checkins" is their number. The other product lets people
check in separately from login; this system has one In, so the numbers can differ from the old report. Notes say
"Not marked out" where it applies and are otherwise empty.

**Distance and waiting time** come from the location a delivery person's phone sends on duty; "-" for everyone else.
- Distance: the sum between points, leaving out inexact points (over 100 m) and impossible jumps (over 120 km/h).
- Waiting: time spent within 100 m of one place for 5 minutes or more. A gap without points counts as neither.
- Location history is deleted after 30 days, so a nightly job saves both totals on the session. It calculates the last 3
  days again, because a phone without internet sends its points late. Today is calculated when read.

These are estimates and will not match the other product to the metre.

## Address
- The app sends the address found by the phone's own lookup, as delivery photos do.
- For the website the server looks it up afterwards with OpenStreetMap's Nominatim, already used for branch addresses.
  It receives the position only, never a name. One lookup a second, in the background, and the same place is not asked
  for twice. Until it is found, the report shows the coordinates.

## Server
- **V240** (next free number; check again before merging)
  - `duty_sessions`: position, accuracy and address of In and of Out, `source` (APP, WEB), `hub_id`, `distance_m`,
    `waiting_seconds`; `branch_id` may be empty, for head office staff; an index on company and start time.
  - `users.shift_start`, optional.
  - Company settings: shift start, weekly off days, first day of attendance.
  - Permission `ATTENDANCE_READ` for company admin, branch manager and hub manager, and the menu entries.
- `POST /me/duty/start` and `/end`: open to all staff, with an optional body (position, address, source; time of Out).
  Sending either twice changes nothing, as now. A delivery person still needs a branch.
- `GET /me/attendance?month=2026-12`: own days and totals. Every staff member, no permission needed.
- `GET /attendance` (pages, also used for My staff today) and `GET /attendance/export`: need `ATTENDANCE_READ`. A manager gets only people placed at
  their own branch or hub, whatever the request asks for.
- `/me/locations` and the live map stay for delivery people only.
- The report, the file and the Attendance page use the same calculation, so they cannot differ.
- The report reads people and sessions in bulk, never person by person: 1,000 staff over 31 days must work.

## Tests
Day rules (weekly off, joining date, several sessions, late, not marked out, sessions that pass midnight), access (a
manager asking for another branch, vendor and customer logins refused), two Ins at once, an Out sent late, distance and
waiting on known tracks, and the file's headers compared with the sample.

## Order of work
1. Server, released first. The installed app keeps working.
2. Website.
3. App, on top of the new design, which itself waits for courier-mobile-app#2 and #3.

One PR per repository.

## Left to the builder
Screen layout within the existing styles, class and field names, and the batch sizes of the jobs.
