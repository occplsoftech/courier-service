# Partner Applications ("Join with us")

Package: `com.courier.modules.partnerapplication`. Migrations: V223; V225 (code optional); V227 (revised form); V292
(from application to branch); V295 (onboarding steps, new form answers);
V303 (delivery partner and business client).

## What it is
The public website's "Join with us" form. A visitor verifies their mobile with a one-time code and applies to become
a franchise partner. Applications land in the website's company and are reviewed in the admin app.

Three kinds: `FRANCHISE` (FR-), `RIDER` = delivery partner (RD-) and `BUSINESS_CLIENT` (BC-), on one shared counter. Everything
below is about franchises unless it says otherwise; the other two are described under "Delivery partner and business client".

| Franchise type | Becomes (phase 3) |
|---|---|
| SUPER | Hub |
| FRANCHISE | Works under a Super Franchise that OCCPL assigns (not chosen on the form) |
| BOOKING | CP (booking branch) |
| DELIVERY | PDP |
| BOOKING_COUNTER | Counter booking only: no pickup or delivery |

No identity documents are collected here. Aadhaar, PAN and other documents are taken later through the KYC module,
and only from shortlisted applicants.

## Public API (no login, `SecurityConfig.PUBLIC_ENDPOINTS`)
- `POST /api/v1/public/partner-applications/otp` `{mobile}` sends a 6-digit SMS code.
  - The code lasts 10 minutes and allows 5 tries.
  - Limits: 1 code per minute and 5 per hour per mobile; 10 per hour per IP.
  - Only the BCrypt hash is stored (`partner_application_otps`).
- `POST /api/v1/public/partner-applications` submits the application.
  - `code` is optional (V225). The website no longer sends one, so the application is saved with
    `mobile_verified_at` NULL. A code that is given must be right, and then marks the mobile verified.
  - Body: code, type, owner, office pincode and address, experience, GST/Udyam, and 1–50 pincodes, each with services
    (DOCUMENT, PARCEL, REVERSE_PICKUP).
  - Also requires `consent: true` and a honeypot field `website`, which must be empty.
  - Limit: 5 per hour per IP.
  - Returns `{referenceNo: "FR-000123", alreadyApplied}`. If the mobile already has an open application, its existing
    reference is returned instead of creating a new one.
  - Office and per-pincode geography is filled from `PublicRateService.place`.
- Company: `app.partner-applications.company-code`. Defaults to `app.public-rates.company-code`. Env:
  `PARTNER_APPLICATIONS_COMPANY_CODE`.

## Revised form (V227)
- **Office PIN code and every serviceable PIN code** also store `zone` and `taluka` from the pincode master.
  - Zone is the regional zone (V171).
  - Taluka is the master's city (V141 keeps Maharashtra's talukas as cities).
  - The public `GET /public/rates/pincodes/{pin}` now also returns `taluka` and `zone`.
- **Required:**
  - `hasOffice`, and `officeAreaSqft` when it is yes.
  - `hasVehicles`, and when it is yes, at least one of `twoWheelers` / `threeWheelers` / `fourWheelers`.
  - `staffCount`, and `reason` (up to 2000 characters).
- **Optional:** `annualIncome`, a range like the monthly turnover.
- **Cut-offs at a PIN code**: `firstCutoff` ("HH:mm") is needed with Premium / Document (DOCUMENT); `secondCutoff`, when given,
  must be later than the first. Since V295 they are kept whatever the service (before, only for DOCUMENT). The website asks for
  both, always.
- **Aadhaar and other uploads stay at KYC**, for shortlisted applicants only.
- **Contact number** on the form and in this module's messages: 93711 21219.

## Admin API (`PARTNER_APPLICATION_READ` / `_UPDATE`)
`/api/v1/partner-applications`:

| Method and path | Purpose |
|---|---|
| `GET` | List. Filters: `status`, `franchiseType`, `q` (matches reference, name, firm, mobile, office pincode, district), `from`, `to` |
| `GET /summary` | Count per status |
| `GET /{id}` | Detail, with pincodes |
| `GET /{id}/history` | Timeline |
| `PATCH /{id}/status` | Change status. Body: `{status, note}` |
| `POST /{id}/notes` | Add a note. Body: `{note}` |

### Statuses
`NEW → CONTACTED / SHORTLISTED / KYC_SUBMITTED / APPROVED / ON_HOLD / REJECTED`.

- Any status can be moved to any other.
- Nothing moves back to NEW.
- APPROVED is final.
- ON_HOLD and REJECTED need a reason.
- Every change and note is written to `partner_application_history`.

### Permissions
Module `PARTNER_APPLICATION`. COMPANY_ADMIN has both permissions (V223 grants them to existing companies).

## Notifications (`PartnerApplicationNotifier`, best effort)
- Applicant: SMS with the reference number, plus an email if one was given.
- Staff: an email to `app.partner-applications.notify-email` (comma-separated). Env: `PARTNER_APPLICATIONS_NOTIFY_EMAIL`.
- WhatsApp status updates need approved Meta templates (phase 3).
- `PARTNER_APPLICATIONS_LOG_CODES=true` logs OTP codes. Use it in dev only.

## From application to branch (franchise module, part 1, V292)
Design: `docs/superpowers/specs/2026-12-24-franchise-part1-design.md`.

- **Franchise details**, set by staff with `PATCH /{id}/details` `{ownership, locationTier, franchiseType}` until the
  branch exists: owned by SELF (the company) or OTHER; TIER_1 airport, TIER_2 metro, TIER_3 industrial belt; type SUPER,
  BOOKING or DELIVERY. FRANCHISE and BOOKING_COUNTER stay on old applications and the website form only. The list and the
  export filter on, and show, ownership and tier.
- **Approvals in order**: Accounts (`ADMIN_LEGAL`), IT & Tech (`TECH`), Operation. A step waits for the one before it, for a
  company admin too. Decisions made before the order existed still count. The third approval makes it APPROVED.
- **Creating the branch** (COMPANY_ADMIN, APPROVED, tier and one of the three types set, once per application):
  - `GET /{id}/branch-setup`: what the form starts with, and which branch holds each requested PIN code.
  - `GET /{id}/branch-setup/places?q=`: PIN codes by number, area, taluka or district (at most 200).
  - `POST /{id}/branch`: branch, login, PIN codes and cut-offs in one transaction. The password is returned once and must be
    changed at first sign-in. A second simultaneous call gets 409 and leaves nothing behind.
- Every service at a PIN code needs two cut-offs, the second later. Kept in `franchise_service_areas`.

| Type | Branch | `branch_pincode_mapping` (one delivery branch per PIN code) |
|---|---|---|
| SUPER | HUB | Free PIN codes are mapped; held ones stay with their branch |
| BOOKING | CP, no delivery | Never mapped, so lookups by PIN code do not pick it |
| DELIVERY | PICKUP_DELIVERY_PARTNER, no booking | All mapped. One held by another branch stops the save, unless its own hub holds it: it moves |

## Delivery partner and business client (V303)
Design: `docs/superpowers/specs/2026-12-24-join-forms-design.md`.

- `POST /api/v1/public/partner-applications/rider`: name, mobile, home PIN code and address, `adult`, `vehicle`, `drivingLicence`
  (must be true for MOTORCYCLE, THREE_WHEELER and VAN), `smartphone`, `workType`, experience, `canStart`, 1–20 `pincodes`.
- `POST /api/v1/public/partner-applications/business-client`: company, contact, mobile, email, pickup PIN code and address,
  `goodsType`, `shipmentsPerDay` (0 is allowed), `services`, and optional GST, designation, weight, destinations, current courier.
- Consent, the honeypot and the 5 an hour per IP limit are as for a franchise; the limit is shared by the three forms. An open
  application is looked up per kind, so one mobile can apply as two kinds.
- Stored in the same columns where the meaning is the same: contact in `owner_name`, company in `firm_name`, address in `office_*`,
  message in `reason`, current courier in `existing_tie_ups`, experience in `business_experience`.
- No licence or identity number is asked for.
- Staff: `GET ?kind=`, `GET /export?kind=`, `GET /summary?kind=` and `GET /summary/new` (how many are NEW per kind). Approved by
  `PATCH /{id}/status`. Franchise-only actions (details, approvals, onboarding, branch) are refused for these kinds.
- The approved page links to New User or New Customer with only the application's id; the screen reads the answers itself.

## Onboarding steps (franchise module, part 2, V295)
Design: `docs/superpowers/specs/2026-12-24-franchise-part2-design.md`. `FranchiseOnboardingService`, steps and checklists in
`OnboardingStep`, progress in `partner_application_steps` (a row only once something is saved).

- `GET /{id}/onboarding`; `PUT /{id}/onboarding/{step}` (`complete: true` also finishes it, and names what is missing);
  `POST /{id}/onboarding/{step}/reopen` `{reason}`.
- Screening, interview and commercial terms (margin %, deposit) run one after another. Finishing screening moves NEW to
  CONTACTED; finishing the interview moves to SHORTLISTED.
- **Accounts cannot approve before the commercial terms are finished.** Approvals already under way carry on. Terms cannot
  be reopened once a department decided; rejecting and reopening the application clears the decisions.
- After approval: agreement. After the branch: KYC and site check (needs the branch's KYC to be COMPLETE), training, rate
  card. Go-live needs every step. It is a record: the branch can book before it, for the pilot shipments.
- SELF-owned franchises have no screening, interview, terms or agreement.
- Saving a step and deciding an approval lock the application row, so terms cannot change under a decision.

**Form answers since V295**, all optional on the API: `areaType` (AIRPORT, METRO, INDUSTRIAL; the detail read adds
`suggestedTier`), `industryServed`, `nearestAirport`, `airportDistanceKm`, `existingTieUps`, `shipmentsPerDay`, `keyShippers`,
`mapLink` (Google Maps links only, because staff open it), `leadSource`. The website form offers only the three types.

## The franchise's own PIN codes (franchise module, part 3, no migration)
Design: `docs/superpowers/specs/2026-12-24-franchise-part3-design.md`. `FranchiseAreaService`, `/api/v1/franchise-areas`, for the
franchise's BRANCH_MANAGER or HUB_MANAGER (own branch) and COMPANY_ADMIN (any franchise, `?branchId=`).

- `GET /mine` `{franchise}`: whether the menu shows. `GET`: PIN codes with services and cut-offs, also those only mapped to the
  branch by the office (no services yet). `GET /places?q=`: PIN codes to add.
- `PUT` `{added, changed, removed}`: only what changed, all or nothing. A PIN code in `changed` gets exactly the services sent.
  One already added, or no longer there, is refused with "Reload the page".
- `removed`, and taking a PIN code over from the franchise's own hub, are for COMPANY_ADMIN only.
- Counts at once, without an approval. Written on the application's timeline as `AREAS_CHANGED`.
- Mapping follows the table above (DELIVERY, SUPER, BOOKING).

## Demand for PIN codes we do not serve (part 4, module `pincodedemand`)
- `PincodeDemandLog.missed(...)` is called wherever a delivery PIN code is refused. Add it to any new place that refuses one.
- One request = one asker (customer, else user, else website visitor) on one day. Never fails the caller.
- A plan (`pincode_plans`, one per company and PIN code) is PLANNED, WATCH, DONE or FAILED. `PincodePlanJob` does the due ones daily
  (`app.pincode-plans.cron`), and catches up after a day the server was down.
- The PIN code master is shared, so switching one on applies to every company.
- Design: `docs/superpowers/specs/2026-12-24-franchise-part4-design.md`.

## Co-loader lanes (module `coloaderlane`, V299)
- TRIAL, LIVE or PAUSED. Live needs an active primary and backup and five trips received since `trial_from`.
- Trips are read live from manifests by `LaneTripQueries`. A received parcel's history row names no manifest: match on the first row
  after it was dispatched.
- The lane's rate is the agreed term only. Trips are priced from the approved rate card.
- Rates and claims are left out of the answer for anyone but a COMPANY_ADMIN.
- Design: `docs/superpowers/specs/2026-12-24-co-loader-lanes-design.md`.

## PIN codes no branch serves
- They can be booked for a partner carrier (V301): see `forwarding.md`.
