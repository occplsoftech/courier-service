# Edit a shipment on the screen it was booked on

## Intent
Owner's request: Edit opens the same screen the shipment was booked on (Shipment Booking, Quick, Cash or Credit), filled
with its saved values, and every field can be changed.

## Decided by the owner (2026-12-08)
- Branch staff, while BOOKED, may also change the credit client, charges and final amount, within the booking limits.
  After BOOKED only the company admin edits, as before.
- A shipment already invoiced, or whose To Pay / COD money is collected: the company admin may still change the amount,
  after a warning. The invoice and the collected money are corrected by hand.
- Shipment number and booking branch: company admin, while BOOKED. The wallet charge is returned and taken again under
  the new number or branch.
- Customer portal and old software shipments keep their price on an edit. The company admin may type another final amount.

## Approaches
1. **Booking components in an edit mode (chosen).** One screen per booking type; edit and booking cannot drift apart.
2. Copies of each booking screen for editing: simpler files, but every later change must be made twice.
3. Extend the old edit page with the missing fields: smallest, but not "the same UI".

## Which screen
`shipments.booked_via` stores it for new shipments. Older rows (null) are read from what each way of booking leaves behind:
old software order id, portal / bulk / API / Quick Booking remarks, and an invoice value or delivery add-ons, which only
Shipment Booking writes. Anything else: Credit with a client, Cash without. Bulk, portal, API and old software shipments
have no screen of their own and open on Credit (with a client) or Cash.
A client added to a Cash or Shipment Booking shipment leaves it on that screen. Quick, Credit and Business Customer Booking
need a client: without one, Quick and Credit shipments open on Cash, Business ones on Shipment Booking. A Quick shipment with
several parcel rows opens on Credit.

## Server
- `GET /shipments/{id}/edit-form`: the screen, everything the screens need that the shipment response lacks, the locked
  fields each with its reason, and the money warnings.
- `PUT /shipments/{id}` takes an optional `form` with the fields only booking had. Without it the request behaves as
  before (the edit table).
- Pricing uses the same steps as booking.
- Wallet: the standing debit is refunded and the new amount debited whenever the amount, number, branch or the paid state
  changes. Counter COD counts as paid, as it does at booking.

## Locks (my calls)
- Payment mode: after BOOKED; portal shipments; Razorpay payments.
- Client: portal shipments.
- Number and branch: not admin; not BOOKED; forwarded to a courier; portal and partner API shipments (they hold the number).
- Amount, when invoiced or paid by Razorpay: branch staff.
- E-Way Bill details once its number is issued.

## Non-goals
Correcting invoices or collected money automatically; changing the edit table.
