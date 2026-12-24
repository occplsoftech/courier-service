# Rider and business client forms ("Join with us")

The business plan's "Join with us" page has three ways in. Franchise partner is live; delivery partner (rider) and
business client say "Coming soon". This adds both, from the website form to the staff's Create screen.

## What it does
- Two one-page forms on the website, `/join-delivery-partner/` and `/join-business-client/`, linked from `/join/`,
  `/business-opportunities/` and the home page.
- Applications land in Partner Applications with the franchise ones, under their own tab: Franchise, Delivery partners,
  Business clients. Each tab shows how many are New.
- Reference numbers: `RD-000124` and `BC-000125`, from the same counter as `FR-`.
- Staff move them through the same statuses. There are no three departments, onboarding steps, tier or branch: anyone who may
  update applications approves with a status change. APPROVED stays final.
- An approved one links to New User (rider) or New Customer (business client), filled in from the application. The address
  carries only the application's id, never personal details.

## Answers
| Rider | Business client |
|---|---|
| Name, mobile, WhatsApp, e-mail | Company, contact person, designation, mobile, WhatsApp, e-mail (required), GST |
| Home PIN code and address | Pickup PIN code and address |
| Vehicle, driving licence yes/no, Android phone yes/no | What they ship, usual weight, shipments per day |
| Full or part time, courier experience, when they can start | Services needed, where they ship, courier used now |
| 1 to 20 PIN codes where they want to work | Anything else |
| Says they are 18 or older | |

Both: how they heard of us, consent. No identity or licence numbers and no documents: those come with KYC.
A motor vehicle needs a driving licence; without one the form says so.

## Approaches
1. **New kinds on `partner_applications` (chosen).** `kind` was made for this in V223. List, statuses, notes, timeline, export
   and the company scoping come for free.
2. Own tables and screens for each. Clean columns, but a second and third copy of the same review screen.
3. Support tickets, like the marketing site's enquiry form. No new table, but the answers become one block of text that
   cannot be filtered or used to fill in the Create screen.

## Rules
- A mobile with an open application of the **same kind** gets that reference back. A rider may also apply for a franchise.
- Franchise-only actions (details, approvals, onboarding, branch) refuse the other kinds.
- Same limits as the franchise form: 5 submissions an hour per address, shared by the three forms, and a honeypot field.
- `PUBLIC_ENDPOINTS`, CORS and the website's nginx name the two new addresses exactly.

## Data (V300)
Nullable columns on `partner_applications`. The rider's PIN codes use `partner_application_pincodes` with no services.
