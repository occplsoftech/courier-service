# Vendor and co-loader billing: design

Covers courier-service and courier-web. Source: *OCCPL vendor and co-loader billing: developer specification*
(11 Dec 2026), reviewed against this codebase on 11 Dec 2026. This document is the design every phase follows; where it
differs from the spec, this document wins and says why.

## Intent
Pay every outside partner (delivery vendor, co-loader, or both) from frozen, priced cost lines written at real
handover events, never from typed amounts. Corrections are credit or debit notes, never edits.

## Decided by the owner (2026-12-11)
| Topic | Decision |
|---|---|
| Parcel level | Box level from the start. Each box of a shipment is a row, scanned by its `<AWB>-NNN` label; part of a shipment may be forwarded. |
| COD | The vendor remits COD weekly into a separate COD ledger. The monthly statement deducts only COD still unremitted. |
| Apps | Responsive web first (partner portal, ops scanning), wrapped as an Android APK later. |
| Splitting a manifest-LR cost | By billed kg: shipment share = its billed kg / LR billed kg x LR cost, stored at pricing time. |
| GST | Per partner and role: `NONE` (default; most partners are unregistered), `RCM` or `FORWARD`. RCM GST is shown on the statement for OCCPL's own liability but is never paid to the partner. |
| TDS | Configurable per partner: section, rate, single and annual thresholds, transporter exemption (declaration on file), higher rate without PAN. Values confirmed by the CA. |
| Approvals | Configurable chain of 1 to 3 steps per subject; the maker can never approve; each step a different person. |
| Existing PDP billing | Migrated into the new module and retired after one month in parallel. |
| First release | Forward billing (phases 1 to 4). |

## What exists and is reused
| Need | Existing | Use |
|---|---|---|
| Vendor | `Branch` with `branchType = PICKUP_DELIVERY_PARTNER` (operations, login, pincodes, GSTIN, PAN) | Stays the operational vendor. The payee record links to it. |
| Co-loader | `CoLoader` (`co_loaders`) | Stays the operational co-loader. The payee record links to it. |
| Linehaul handover | `Manifest` (co-loader, vendor, co-loader LR `forwardingNumber`, vehicle, dispatch OTP) | Extended in phase 3 (seal, vendor pickup mode, box scan, close/price). |
| Last-mile handover | DRS (`delivery_assignment`, vendor or co-loader) with POD | The last-mile event in phase 3. |
| Vendor rates, cost lines, statements | `pdp_rate_cards`, `pdp_earnings`, `pdp_statements` | Generalised in phases 2 to 4, data migrated, then retired. |
| API couriers | `forwarding` (`Shipment.forwardCost`) | Becomes a cost line in phase 3. |
| Lane data | `Pincode` (zone, regional zone, ODA), `City`, tariff zones | Lane matching in phase 2. |
| Audit | `AuditService.record(...)` | Every money and master change. |

## Corrections to the spec
1. **RCM GST** is not added to the payable (spec totals always paid GST).
2. **TDS** has thresholds, the transporter exemption and the no-PAN rate; section numbers are settings, not code
   (the Income-tax Act 2025 renumbers 194C; the CA confirms).
3. **Billed once** is enforced on a `cost_line_box` link `(company, leg, box, attempt)` among non-reversed lines, not on
   `(partner, leg, piece)`: a cost line can cover a whole manifest LR, and a box must not be billed twice on a leg by two
   partners. `attempt` lets an RTO'd box be forwarded again.
4. **Manifest-LR split** by billed kg is stored per shipment on the link rows (needed by RTO % of forward and margins).
5. **Pricing order** is fixed: base freight -> line minimum -> percentage add-ons (fuel) on that -> flat add-ons (docket,
   ODA, handling) -> each add-on's own minimum -> round to 2 decimals per cost line.
6. **Linehaul lane** is the manifest's destination (vendor hub or delivery branch city), not each parcel's pincode.
7. **Lane precedence**: pincode group > destination city with origin city > destination city > zone > default. A tie is
   checked per (leg, level, origin, destination, pincode group).
8. **Card date**: forward = handover date; RTO and reverse = the date the RTO or pickup started. Statement month: forward
   by handover, RTO and reverse by inscan (spec rule 3). A statement takes every confirmed unbilled line with an event
   date on or before its period end; later confirmations roll forward.
9. **Monthly fixed** lines are written on the 1st for the previous month (arrears).
10. **Invoice match** tolerance is ±1 rupee (paise rounding), shown as a round-off.
11. The spec's "Ops head" approval step is a configurable step, not a fixed role.
12. Multi-company: every table carries `company_id` (`CompanyOwnedEntity`).
13. `PdpEarningService.reprice` breaks "never recalculated" and is replaced by notes when PDP is migrated (phase 2).

## Data model
Money `DECIMAL(12,2)`, weights `DECIMAL(10,3)`, ids `BINARY(16)`, every table `CompanyOwnedEntity` (audit columns, soft
delete, version). Phase 1 tables are exact; later tables are the plan and are refined in their phase.

### Phase 1
**`shipment_boxes`**: one row per box. `shipment_id`, `box_no` (1..n), `label` (`<AWB>-NNN`, as printed by
`PackageId`), `actual_kg`, `length_cm`, `width_cm`, `height_cm` (null until weighed), `weighed_at`, `weighed_by`,
`status` (`ACTIVE`, `REMOVED`). Unique `(shipment_id, box_no)`.
- Created by an idempotent `ensure(shipmentId)`: eagerly after `ShipmentEvent.Booked`, and on demand wherever boxes are
  read or scanned. Not every booking path publishes `Booked` (imports, legacy), so `ensure` is the guarantee and no
  backfill of old shipments is needed.
- If the shipment's package count rises, missing boxes are added; if it falls, the highest unused boxes become
  `REMOVED` (phase 3 refuses to remove a box already on a manifest).

**`billing_partners`**: the payee. `name` (unique per company), `status` (`ACTIVE`, `INACTIVE`),
`vendor_branch_id` (a PDP branch; unique), `co_loader_id` (unique), roles = whichever links are set (at least one).
`contact_person`, `mobile` (unique when set; the partner-app login later), `email`, `city`, `pickup_from_office`,
`credit_days`, `notes`.
- Tax: `gstin`, `vendor_gst_type`/`vendor_gst_rate`, `coloader_gst_type`/`coloader_gst_rate` (`NONE`, `RCM`,
  `FORWARD`), `pan`, `constitution` (`INDIVIDUAL`, `HUF`, `FIRM`, `COMPANY`, `OTHER`), `tds_section` (default `194C`),
  `tds_rate` (null = from constitution: 1% individual or HUF, 2% others; 20% without PAN), `tds_single_threshold`
  (default 30,000), `tds_annual_threshold` (default 1,00,000), `tds_exempt` with `tds_exempt_reason` (transporter
  declaration).
- `carry_negative_balance` (default true), `bank_review_required` (set while a bank change awaits approval).

**`billing_partner_banks`**: `partner_id`, `account_holder`, `account_number`, `ifsc`, `bank_name`, `status`
(`PENDING`, `ACTIVE`, `REJECTED`, `REPLACED`). One `ACTIVE` per partner. A new account is `PENDING` until its approval
request is approved; the previous `ACTIVE` one stays in use until then and becomes `REPLACED`. Account numbers are
masked for everyone but the company admin.

**`approval_policies`**: one row per company and `subject_type` (`PARTNER_BANK`, later `RATE_CARD`, `ADJUSTMENT_NOTE`,
`PARTNER_STATEMENT`). `step_roles` holds the ordered steps (1 to 3) as a comma-separated list of role codes, e.g.
`ACCOUNTS,COMPANY_ADMIN`; each names the role whose holder may decide that step. `admin_may_decide_any_step` defaults to
true. No policy means one step, decided by the company admin. A list column is enough for at most three steps and keeps
the policy and its snapshot on the request in the same shape.

**`approval_requests`** and **`approval_decisions`**: `subject_type`, `subject_id`, `summary`, `maker_id`, `status`
(`PENDING`, `APPROVED`, `REJECTED`, `CANCELLED`), `current_step`, `step_roles` and the admin flag (copied from the policy when raised, so a
later policy change doesn't move open requests). A decision records step, decider, `APPROVE`/`REJECT`, comment. Rules:
the maker never decides; one person decides at most one step of a request; the decider holds the step's role (or is
company admin when allowed). Approving the last step runs the subject's handler (e.g. activates the bank account).

**Seed** (migration): one partner per PDP branch and per co-loader of each company; a PDP branch and a co-loader with the
same name (ignoring case and spaces) in one company become one partner with both roles. GSTIN and PAN are copied from
the branch. GST type is `NONE` unless the branch has a GSTIN, then `FORWARD` at the branch's GST %; the CA reviews.

### Later phases (plan)
- **Phase 2**: `rate_cards` (partner, role, version, valid from/to, billing unit, weight type, divisor/CFT, compare
  level, rounding step, GST copied from the partner role, status, maker, approver), `rate_lines` (leg, lane fields,
  basis and its parameters, fallback), `rate_slabs`, `rate_addons`, `rate_collection_shares`, `rate_fixed_customers`;
  the pure pricing engine and simulator; PDP rate cards migrated.
- **Phase 3**: `cost_lines` (partner, leg, unit ref, card + version + line, basis, inputs JSON, freight, add-ons JSON,
  taxable, GST type and rate, status, event date, statement, replaces), `cost_line_boxes` (line, box, shipment, attempt,
  billed kg, split amount); manifest additions (seal, mode, close, hub inscan); DRS pricing; API-courier lines; PDP
  earnings migrated.
- **Phase 4**: `partner_statements` (extending PDP statements), `adjustment_notes`, `line_disputes`,
  `partner_invoices`, `partner_payments`.
- **Phase 5**: RTO and reverse legs, `reverse_requests`, `partner_collections`, COD ledger with weekly remittance.
- **Phase 6**: monthly fixed generation. **Phase 7**: partner portal, APK, reports.

## Who may do what (phase 1)
| Action | Who |
|---|---|
| See partners | Company admin |
| Add, edit, deactivate, import partners | Company admin |
| Change bank account | Company admin (raises an approval request) |
| Decide an approval step | Holder of the step's role (company admin when allowed), never the maker |
| Set approval policies | Company admin |
A dedicated permission module for vendor billing is added in phase 4 with the accounts screens; until then these are
company-admin screens.

## API (phase 1)
- `GET /api/v1/shipments/{id}/boxes`: ensures and lists the boxes.
- `GET/POST /api/v1/billing-partners`, `GET/PUT /api/v1/billing-partners/{id}`, `POST .../{id}/activate|deactivate`.
- `POST /api/v1/billing-partners/{id}/bank`: proposes a bank account (approval request).
- `POST /api/v1/billing-partners/import/preview` and `POST /api/v1/billing-partners/import` (multipart).
- `GET /api/v1/approvals?status=PENDING`, `POST /api/v1/approvals/{id}/approve|reject`, `POST .../{id}/cancel` (maker).
- `GET/PUT /api/v1/approval-policies/{subjectType}`.

## Excel import (partners)
One sheet, header names matched ignoring case and spaces: Name*, Role* (`Vendor`, `Co-loader`, `Both`), Vendor branch
code (required for the vendor role), Contact person, Mobile, Email, City, Pickup from office (Yes/No), Credit days,
GSTIN, GST type and rate per role, PAN, Constitution, TDS rate, TDS exempt (Yes/No), Notes. Rate lines (spec sheet 2)
come with phase 2.
- A vendor must be an existing PDP branch (by code): creating a vendor branch stays in the PDP onboarding screen. A
  co-loader that doesn't exist yet is created.
- Preview validates every row (required fields, duplicate name or mobile in the file or the company, unknown branch
  code, GSTIN and PAN format, numbers) and lists all errors. Import saves only the valid rows (create, or update the
  partner with the same name) and reports the rest. Bank accounts are not imported (each goes through approval).
- The reading and validation helpers are shared (`shared/excel`), for the later imports.

## Must not happen
- A box billed twice on one leg, by one partner or two.
- A cost line changed after it is written; an approved card or a closed statement edited.
- A payout to a bank account that hasn't been approved.
- One person creating and approving the same thing.
- RCM GST paid to a partner.

## Testing
Every phase ships with exact-rupee golden tests (the spec's acceptance tests plus the corrections above) and runs both
full suites. Phase 1: box ensure (create, grow, shrink, idempotent, concurrent), partner rules (roles, uniqueness, tax
defaults, deactivate), seeding SQL against MySQL, bank change approval end to end, approval rules (maker, distinct
deciders, roles, admin override, policy snapshot), import preview and apply.
