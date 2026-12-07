# Partner Applications ("Join with us")

Package: `com.courier.modules.partnerapplication`. Migrations: V223; V225 (code optional); V227 (revised form).

## What it is
The public website's "Join with us" form. A visitor verifies their mobile with a one-time code and applies to become
a franchise partner. Applications land in the website's company and are reviewed in the admin app.

Phase 1 covers franchise partners only (`kind = FRANCHISE`). RIDER and BUSINESS_CLIENT come in phase 2.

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
- **Premium / Document (DOCUMENT) at a PIN code** needs `firstCutoff` ("HH:mm"); `secondCutoff` is optional and, when
  given, must be later than the first. They are stored per PIN code and dropped for other services.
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

## Later phases
- **Phase 2:** rider and business client forms; flags for pincodes that overlap existing branches; assigning an owner.
- **Phase 3:** shortlisting creates the Hub, CP or PDP with an owner login and a KYC link; WhatsApp status updates;
  reports.
