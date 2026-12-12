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
| COD | The vendor remits COD weekly into a separate COD ledger. The monthly statement deducts only COD still unremitted. **Changed 2026-12-12 (phase 5)**: the branch wallet stays the record of what a vendor owes; statements show collections for information and deduct nothing. |
| Reverse | **2026-12-12 (phase 5)**: price today's return-to-sender flow (RTO leg) and today's portal return pickups (reverse-pickup leg); no new request module. |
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
13. `PdpEarningService.reprice` breaks "never recalculated" and is replaced by notes when PDP earnings move to cost lines (phase 3).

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
- **Phase 2**: done; see "Phase 2: rate cards" below.
- **Phase 3**: done; see "Phase 3: cost lines" below. Manifest seal, mode, close and hub check-in came in phase 8.
  Still to come: API-courier (forwarding) lines.
- **Phase 4**: done; see "Phase 4: statements, notes, invoices and payments" below. PDP statements are separate and
  untouched while both run.
- **Phase 5**: done; see "Phase 5: returns and collection shares" below. Dropped by the owner: `reverse_requests` and the
  COD ledger with weekly remittance (the branch wallet keeps settling collections).
- **Phase 6**: done; see "Phase 6: monthly fixed charges" below.
- **Phase 7**: done (partner portal and reports); see "Phase 7: partner portal and reports" below. The Android APK
  comes after the portal (owner's choice); co-loaders have no logins and admins keep acting for them.
- **Phase 8**: done (forwarding manifest); see "Phase 8: forwarding manifest" below.

## Phase 2: rate cards
**Tables** (V254): `rate_cards` (partner, role, version, valid from/to, billing unit, weight type, divisor or CFT
factor, compare level, rounding step, GST type and rate, status DRAFT / PENDING_APPROVAL / APPROVED / RETIRED, source
MANUAL / NEW_VERSION / PDP_COPY, previous card, submitted and approved by/at), `rate_lines` (leg, lane, basis and its
parameters, fallback), `rate_slabs`, `rate_addons`, `rate_collection_shares`. One version number per partner and role.
- **Legs**: FIRST_MILE, LINEHAUL, LAST_MILE, RTO, REVERSE_PICKUP (first mile added for PDP pickup rates).
- **Lanes**, most specific first: pincode group (`dest_pincodes`, a comma list on the line), city from an origin city,
  city, district (added for PDP district cards), zone, default. Two lines for the same leg and lane can't be approved.
- **Bases**: PER_KG, SLAB_KG (whole weight at the slab it falls in; slabs start at 0, follow on, half-open), BASE_PLUS_KG,
  PER_BOX, BOX_MIN_PLUS_KG, PER_LR, PER_TRIP, PCT_OF_VALUE, PCT_OF_FORWARD (RTO and reverse only, with a per kg / box /
  LR fallback when forward freight is unknown), FREE. `MONTHLY_FIXED` moves to phase 6.
- **Add-ons**: per leg or every leg; percentages first, then flat amounts; ODA, appointment and office pickup only on
  the parcels they concern; each with its own minimum. Collection shares are stored now and used from phase 5.
- **Engine** (`rating/RateEngine`): pure, no database; weights box by box or per LR, volumetric by divisor or CFT,
  rounded up to the step; amounts HALF_UP to paise; each result carries its working steps. Golden tests hold the spec's
  examples to the rupee.
- **Life cycle**: a draft is edited freely; sending it checks it (all problems at once) and raises a RATE_CARD
  approval. On approval the approved version it replaces ends the day before it starts; rejected or withdrawn, it goes
  back to draft. A card must start after every approved version's start; only one draft or waiting version at a time.
  An approved card is never edited (the service refuses; no database trigger): "new version" copies it into a draft
  starting tomorrow at the earliest.
- **Readers**: company admins; an approver may open and simulate a card waiting for them.
- **Copy from PDP rates**: makes one DRAFT vendor card per partner with current PDP rates and no vendor card yet (it is
  not a migration: each draft is checked and approved like any card). Delivery cards become last-mile SLAB_KG lines
  (minimum chargeable weight as minimum kg), pickup cards first-mile lines, a return fee an RTO per-LR line; district
  cards become district lanes, the default card the default lane; mathadi, ODA and failed-attempt fees become add-ons
  from the default card. Actual weight, no rounding, as PDP billing. What the rules would refuse (e.g. slabs not from
  0 kg) is reported per partner. PDP billing keeps using the PDP rates until phase 3.
- **API**: `GET/POST /api/v1/rate-cards`, `GET/PUT/DELETE /api/v1/rate-cards/{id}` (delete: drafts only),
  `POST .../{id}/submit`, `POST .../{id}/new-version`, `POST .../{id}/simulate` (nothing saved),
  `POST /api/v1/rate-cards/copy-from-pdp`, `GET /api/v1/rate-cards/lane-lookup?pincode=` (city, district, zone, ODA).
- **Web**: Vendor Billing → Rate Cards (list, copy from PDP, editor with lines, slabs, add-ons and shares, read-only
  when not a draft, simulator); Approvals links to the card.

## Phase 3: cost lines
**Tables** (V255): `cost_lines` (partner, role, vendor branch or co-loader, leg, source MANIFEST_DISPATCH / DELIVERY /
PICKUP and its id, unit MANIFEST or SHIPMENT, unit ref, segment, attempt, event date, status PRICED / UNPRICED /
REVERSED, reason, card + version + rate line, lane, basis, billed kg, boxes, freight, add-ons total and JSON, taxable,
GST type, rate and amount, working, statement, priced / reversed at and by) and `cost_line_boxes` (line, box, shipment,
leg, segment, attempt, billed kg, amount, `live` 1 or NULL). One line per (leg, unit, segment, attempt); a box is
claimed once per (leg, segment, attempt) while live, so nothing is billed twice; a reversed line frees its boxes.
- **When**: after the handover commits (listeners, AFTER_COMMIT, a new transaction; a failure is logged and never
  undoes the handover):
  - **Pickup** by a Pickup-Delivery Partner (not a self drop), once the shipment exists: first mile, vendor.
  - **Manifest dispatched to a co-loader**: linehaul, co-loader. To the delivery branch's postal code, else the first
    shipment's pincode (direct delivery); from the booking branch. Each manifest is its own segment, so a shipment
    carried on two hops gets one charge per hop. A vendor branch on a manifest without a co-loader is not charged
    linehaul: the vendor is paid for its delivery.
  - **Delivery**: last mile, by the vendor branch or co-loader on the DRS, else the delivery branch when it is a
    Pickup-Delivery Partner.
  - **Cancellation** reverses open pickup and delivery lines; linehaul stays (the goods were carried).
- **Pricing**: the partner's approved card for the event date (India). A card billed per manifest LR (and a co-loader
  with no card) gives one line for the manifest; otherwise one line per shipment. Each shipment is a parcel and each
  box a piece; unweighed boxes share the shipment's weight equally (noted in the working). GST = taxable × rate (0 for
  NONE); payable to the partner is taxable + GST only when GST is charged forward (RCM is ours to pay). The taxable
  amount is split over the boxes by billed kg, rounded to paise, the difference to the heaviest box.
- **Frozen**: a priced line is never priced again; a new card applies to new handovers only.
- **Unpriced**: no billing partner linked, no approved card covering the day, no lane, no weight. The line is written
  with the reason and still claims its boxes. "Price unpriced" deletes those lines and writes the work again.
- **Past work**: "price past work from" a day (at most 62 days back) runs pickups, co-loader manifests and deliveries
  since then; work already written is skipped, so it can be run again.
- **Parallel run**: PDP earnings are untouched and keep paying; each vendor pickup and delivery line shows the PDP
  earning for the same work. Historic PDP earnings are not migrated. PDP billing is retired after a month of matching.
- **Not yet**: API-courier forwarding (the provider is not a billing partner), manifest seal / close / hub inscan, RTO
  and reverse legs (phase 5), re-attempt lines (attempt stays 1; failed attempts are an add-on on the delivery).
- **API** (company admin): `GET /api/v1/cost-lines?partnerId&leg&status&from&to&q&page&size` (page and totals by
  status; default this month), `GET /api/v1/cost-lines/{id}` (boxes and working), `POST .../price-unpriced`,
  `POST .../backfill?from=`.
- **Web**: Vendor Billing → Cost Lines (totals by status, filters, unpriced reasons, a line's working and boxes, PDP
  amount and difference, price unpriced, price past work).

## Phase 4: statements, notes, invoices and payments
**Tables** (V256): `partner_statements` (one per partner and month, `STyyMM-NNNN`), `adjustment_notes` (`CNyyMM-` /
`DNyyMM-`), `line_disputes` (one open dispute per line), `partner_invoices` (one per statement), `partner_payments`
(one per statement, PAID or RECEIVED); `cost_lines.statement_id` now has its foreign key.
- **Drafting**: on the 1st at 03:20 IST for the month before (`vendor-billing.statements.cron`), or by an admin for any
  month that is over, for every partner or one. A statement takes the partner's priced lines up to the month's end not
  yet on a statement and not under an open dispute, and the approved notes not yet billed. Drafting again is safe: a
  partner who has the month already keeps it (spec test 15); work priced later goes on the next month. Unpriced lines
  are left out and counted so the admin can price them.
- **Money**: taxable = lines + notes (credit +, debit −). GST grouped by type and rate, rounded per group to paise;
  only FORWARD GST is on the partner's invoice and paid to them, RCM is ours to pay. Net = invoice value − TDS −
  collections (0: see phase 5) + brought forward. A negative net is receivable; the latest approved receivable is
  carried into the partner's next statement (marked CARRIED) when the partner's carry-forward switch is on.
- **TDS** (194C by default; values to be confirmed by the CA): none when exempt or nothing is taxable; none while this
  statement is within the single threshold (₹30,000) and the financial year's taxable so far within the annual
  (₹1,00,000). Otherwise on the taxable at the partner's own rate, else 20% without a PAN, 1% for an individual or HUF,
  2% for others. When the year first passes the annual threshold, earlier untaxed amounts this year are added to the
  base. Rounded to whole rupees. The working is saved as a sentence on the statement.
- **Flow**: DRAFT → (send) SENT → (accept) ACCEPTED → invoice → MATCHED → (submit) PENDING_APPROVAL → APPROVED →
  PAID (or SETTLED by a receipt; SETTLED at once for a zero net). Admins record the partner's accept and disputes for
  them until the partner portal (phase 7). While DRAFT or SENT a line can be disputed: it leaves the statement, which
  is worked out again (spec test 17), and waits under Notes and disputes. DRAFT or SENT can be withdrawn: lines and
  notes are freed and a carried receivable goes back to APPROVED. After that the statement is read-only (service rule).
- **Invoice**: needed only when forward GST > 0. It matches when taxable and GST are each within ₹1 of the statement
  and the GSTIN equals the partner's (which must be on file). A mismatch is listed and the invoice can be replaced.
  No file upload yet.
- **Approval**: the configured chain for STATEMENT; due date = approval day + the partner's credit days. A rejection
  sends it back to MATCHED (or ACCEPTED). Approvers who are not admins can open it from their inbox, read-only.
- **Payment**: the amount must equal the net exactly, dated today or earlier; a reference for every mode but cash.
  Bank modes need the partner's approved account, which is recorded with the payment. The bank upload file (CSV) lists
  the chosen approved statements whose partner has an approved account; cells starting with = + - @ are quoted against
  spreadsheet formulas.
- **Notes**: credit (pay more) or debit (pay less), amount before GST, GST from the partner's settings for the role,
  through the ADJUSTMENT_NOTE approval chain; approved notes go on the next statement. **Disputes** settle as: our
  amount stands (the line goes on the next statement), a note (raised for approval; the line goes on as priced), or
  withdrawn (the line is reversed and never billed).
- **TDS register**: per financial year, statements approved or later with TDS, with PAN, section, rate, base; CSV.
- **API**: `GET/POST /api/v1/statements` (search; `generate?period&partnerId`), `GET /api/v1/statements/{id}`, `POST
  .../{id}/send|dispute|accept|invoice|submit|pay|receive`, `DELETE .../{id}` (withdraw), `GET .../to-pay`, `POST
  .../bank-file`, `GET .../tds-register?fy=`, `GET/POST /api/v1/adjustment-notes`, `GET .../{id}`,
  `GET /api/v1/line-disputes`, `POST .../{id}/resolve`. Company admins, except reading a statement or note, which its
  approvers may also do.
- **Web**: Vendor Billing → Statements (draft, list, To pay with the bank file, TDS register), a statement's page,
  Notes and Disputes, and a read-only note page for approvers.

## Phase 5: returns and collection shares
**Tables** (V257): `cost_lines.status` adds `PROVISIONAL` (widened to 12), `source_type` adds `RTO`;
`partner_collections` (one row per delivery line and component); `partner_statements.shares_taxable` and `collected`.
- **RTO leg**: the parcel's return to the sender is priced for whoever held it when it started: the vendor or
  co-loader on its delivery run sheet, else the Pickup-Delivery Partner branch where the return was started (our own
  branches cost nothing). Written when the return starts (`RtoStarted`) with the card in force that day, as
  PROVISIONAL, which is never billed. When the booking branch scans it in (new `RtoReceived` event) or it is handed
  back (`Returned`), the line becomes PRICED with that day as its date, so it is billed in the month the parcel came
  back. A PCT_OF_FORWARD line is worked out on the same card's last-mile freight for the parcel; when the card has no
  last-mile line the line's fallback rate applies. The backfill includes returns started in its window.
- **Return manifests** to a co-loader stay LINEHAUL lines (each hop is its own segment), not an RTO linehaul.
- **Reverse pickup leg**: a pickup is priced on REVERSE_PICKUP instead of FIRST_MILE when its shipment is flagged as a
  return pickup or its portal booking is the return of another booking (checked both ways because the flag is set by
  a listener on the same event).
- **Collection shares**: when a last-mile line for one shipment is priced and the shipment's payment mode collects at
  delivery, what the partner collected is recorded: portal COD → COD amount and COD fee; otherwise to-pay freight,
  to-pay charge, docket (AWB booking charges) and COD fee, each before GST and only when above zero. Each row carries
  the card's share % (0 when the card has none) and amount = collected × % / 100, rounded half up to paise, and the
  line's GST type and rate. Shares follow their line: a statement takes the active shares of the lines it bills, so a
  dispute or withdrawal needs nothing extra, and reversing the line reverses its shares. Spec example: freight 1,000,
  to-pay charge 100, docket 100 at 50% → collected 1,200, share 100.
- **Money**: taxable = lines + shares + notes. `collected` is shown on the statement for information; the cash is
  settled through the branch wallet as today (to-pay at in-scan, COD at delivery), so nothing is deducted
  (`collections` stays 0).
- **Web**: cost lines show "On its way back" (PROVISIONAL) as its own tile and status and "Returned to sender" as the
  source; a statement shows the share of collections in its summary and in its own table, and the amount collected as
  a note.

## Phase 6: monthly fixed charges
**Tables** (V258): `rate_lines` adds `fixed_mode` (PER_CUSTOMER or GROUP) and the group's amount, pro-rata, LR cap and
rate above the cap; `rate_fixed_customers` (one row per ticked business customer on a line: its amount, covered
from/to, pro-rata, cap and rate above cap; unique per line and customer); `cost_lines.source_type` adds
`MONTHLY_FIXED`, `unit_type` adds `CUSTOMER` and `GROUP`, and `fixed_lrs` / `fixed_days` are added.
- **Card**: a MONTHLY_FIXED line has no destination (it covers the ticked customers wherever they go) and no per-kg
  fields. Only active BUSINESS customers can be ticked; covered-from defaults to the card's start. PER_CUSTOMER needs
  each customer's amount; GROUP needs the group's amount and drops per-customer amounts and caps. A cap and its rate
  above the cap are given together. A customer may not be on two fixed lines of the same leg on one card at once.
  Fixed lines are left out of the rating engine (and the simulator).
- **Fixed wins**: when a shipment's business customer is covered on the work's date by a fixed line of the card in
  force for that partner and leg, the shipment gets a ₹0 PRICED line (basis MONTHLY_FIXED, "Monthly fixed") that
  claims its boxes, so its volume is counted and it is never priced again. In a co-loader manifest the covered
  shipments are left out and the manifest LR is priced on the rest (no manifest line when every shipment is covered).
- **Month's charge**: written when the month's statements are drafted (the monthly job and the admin's draft both go
  through it), before the statement is built, once per line, customer (or group) and month (the segment is a name UUID
  of line, unit and month, so it is never written twice). Per customer: amount × covered days ÷ days in month when
  pro-rata (else the full amount), plus (LRs − cap) × rate above the cap; LRs are the distinct shipments with a ₹0 fixed
  line on that rate line in the month. A month with no shipments is still charged and shows 0 LRs. A group writes one
  line ("Group of N customer(s)") for the days at least one customer was covered, its LRs summed. The covered days are
  clipped to the card's validity, so when a card is replaced mid-month each version charges its own days; a full-month
  (not pro-rata) charge falls to the version in force at the end of the customer's covered days. The line's date is the
  last covered day, its GST the card's, freight = fixed amount, add-ons = above-cap amount.
- **Spec examples** (Nov 2026, in tests): Apex ₹15,000 full month, 14 LRs; Kiran ₹8,000 from 16 Nov → ₹4,000; Vardhan
  ₹10,000 with 0 LRs; cap 10 at ₹120 adds ₹480 for Apex; group ₹25,000, cap 15 at ₹120 with 14 + 6 + 0 LRs → ₹25,600.
- **Web**: the rate card editor offers "Monthly fixed (ticked customers)": the lane inputs give way to the mode, the
  group's fields and a list of ticked business customers with their own fields. Cost lines and statements show a fixed
  line's LRs and days ("14 LRs · 30 days") and a covered shipment as "covered by the monthly charge".

## Phase 7: partner portal and reports
**Tables** (V259): `line_disputes` adds `evidence_url` and `raised_by_partner`; `partner_invoices` adds `file_url` and
`sent_by_partner`.
- **Who is a partner**: a BRANCH_MANAGER (not a company admin, not platform staff) whose branch is a
  PICKUP_DELIVERY_PARTNER branch linked to a billing partner (`billing_partners.vendor_branch_id`). Vendors only;
  co-loaders have no logins. `PartnerPortalAccess` (a Spring bean used in `@PreAuthorize`) decides; the admin flows are
  unchanged.
- **What the partner sees** (`/api/v1/partner-portal/**`, web PDP Management → My Billing): what waits for them (SENT
  statements to review; ACCEPTED or not-matching statements with forward GST to invoice), its own cost lines with their
  working (PDP amounts hidden) and totals, and its statements once sent (never a DRAFT). A statement is read through
  `GET /statements/{id}`, which lets the owning partner in.
- **What the partner does**: while SENT, accept, or dispute a line with a reason, the amount they expect (not negative)
  and an optional photo or PDF; once accepted with forward GST, send the GST invoice with its copy (required). The same
  state rules and invoice matching as the admin's apply. Files: PDF, JPEG or PNG by their bytes, at most 5 MB, checked
  before anything changes and stored (S3 via `FileStoragePort`) under `vendor-billing/<company>/<statement>/` after the
  change, so a storage failure rolls it back. Links are presigned for 10 minutes, for the admin or the owning partner
  (`GET /statements/{id}/invoice-file`, `GET /line-disputes/{id}/evidence`). The admin statement page shows the links and
  marks what the partner raised or sent.
- **Reports** (admins, `/api/v1/vendor-billing/reports/**`, web Vendor Billing → Billing Reports; at most 92 days; each
  downloads as Excel):
  - *Margin*: shipments booked in the period (not cancelled); revenue = charges net of GST; cost = live box amounts on
    cost lines + ACTIVE collection shares + the monthly fixed charges of the period's months spread evenly (to the paisa,
    the last shipment taking the remainder) over the shipments each covered (its ₹0 lines, by customer unless GROUP).
    Totals, by lane, by customer (largest revenue first) and the 200 lowest-margin shipments.
  - *Partner scorecard*: lines and priced cost, deliveries and average booking-to-delivery days, returns and RTO %
    (of delivered + returned), linehaul LRs, shipments handled that were reported DAMAGED, disputes and how many went the
    partner's way (NOTE or WITHDRAWN).
  - *Fixed deals*: each month's fixed charge with its LRs, cost per LR and how much of the cap was used.

## Phase 8: forwarding manifest
Additive: the load sheet → THC → In Scan flow stays as it was.
**Tables** (V260): `manifests` adds `seal_number`, `transport_mode` (ROAD/RAIL/AIR), `vendor_pickup_user_id`,
`vendor_pickup_at`, `hub_received_at`, `hub_received_by`; `shipment_boxes` adds `weigh_source` (SCALE/MANUAL) and
`weigh_photo_url`; new `manifest_box_exceptions` (SHORT/EXCESS per manifest and label, with who resolved it and how).
- **Stage**: `ManifestStatus` is unchanged; the response carries a computed stage: DRAFT, IN_TRANSIT, RECEIVED_AT_HUB,
  COMPLETED. Close and pricing happen as the manifest leaves, so there is no separate CLOSED step.
- **Close check**: before dispatch the manifest is priced dry (`ManifestCostCheck`, nothing saved): the co-loader's
  linehaul and each shipment's last mile for the vendor (or the PDP delivery branch). Dispatch is refused, naming up to
  five parcels, only when that partner is a billing partner and a parcel cannot be priced. An unexpected error in the
  check is logged and does not block. The THC dialog shows the estimate per leg
  (`GET /manifests/{id}/cost-estimate`, MANIFEST_DISPATCH) and disables DISPATCH while blocked.
- **Seal and mode** are entered on the THC dialog and saved at dispatch.
- **Vendor pickup**: when a vendor (no co-loader) collects the manifest, staff send an OTP to the vendor's contact (the
  branch manager, else an active branch user with a mobile) and enter the code the vendor gives them. It reuses the
  dispatch OTP fields with the vendor's user; dispatch with vendor pickup needs that OTP verified and unexpired.
- **Box weighing** (Movement → Weigh Boxes): scan a box label (or a single-box AWB); SCALE weights need no photo, MANUAL
  (typed) weights need a JPEG or PNG photo of the reading (at most 5 MB, checked by its bytes, presigned for 10 minutes).
  The three sizes go together or not at all.
- **Hub check-in** (vendor: PDP Management → Receive Manifests; admin: Vendor Billing → Short and Extra Boxes): scan the
  box labels of a manifest that has left. Expected boxes not scanned are SHORT; labels not on the manifest are EXCESS.
  Both are kept for the office, which resolves each with a note. Check-in changes no shipment status and no money: the
  usual In Scan still moves shipments, and linehaul stays priced at dispatch.
- **Not done**: part-shipment forwarding, API-courier lines, partner app POD/RTO photos and reverse pickup capture.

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
GSTIN, GST type and rate per role, PAN, Constitution, TDS rate, TDS exempt (Yes/No), Notes. Importing rate lines
(spec sheet 2) is not built yet; cards are entered on screen or copied from PDP rates (phase 2).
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
deciders, roles, admin override, policy snapshot), import preview and apply. Phase 2: engine golden tests, card rules (dates, slabs, lanes, ties, add-ons, shares), versioning
and approval (previous version closed the day before), the PDP copy mapping (and that a copied card prices as PDP
billing did), V254 against MySQL.
