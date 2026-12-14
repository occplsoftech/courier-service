# Partner Status from Shipway

**Why.** Shipments are handed by hand to outside couriers (Bluedart, Delhivery, Anjani and others): the office makes a DRS for
a co-loader and types each shipment's forwarding number. Today staff look each number up on the courier's site and update
our shipment by hand. The company already has a Shipway account, and Shipway tracks most Indian couriers by their AWB through
one API. We use it to bring the partner's status into our software on its own.

The old software did not do this either: its co-loader DRS status was set by hand (Delivery Updation, Update DRS). Its only
Shipway link was a "Trigger Shipway Push Deliveries" button in Settings, run on its server.

**Goals.**
- Every shipment on a co-loader DRS with a forwarding number is tracked through Shipway without anyone asking.
- Partner says Delivered: our shipment is Delivered, at the partner's delivery time.
- Partner says RTO / returned: our shipment starts its return to the sender.
- Anything else: the partner's latest status line is shown on the shipment and on the DRS. No status change.

**Non-goals.** International bookings' forwarders (Aramex, DPD...). Shipway webhooks (a later step if an hour is too slow).
Booking with a courier through Shipway. Couriers Shipway does not support (they stay manual).

**Anti-goals.** Never move a shipment backwards or undo something staff did by hand. Never send our customers messages we did
not decide to send. Never put the Shipway licence key in logs, responses or the browser.

## Approaches
1. **We ask Shipway on a timer (chosen by the owner).** Register each forwarded shipment with Shipway, then ask for its status
   about once an hour. Simple, needs nothing switched on at Shipway, a failed check is caught by the next one. Status can be
   up to about an hour late.
2. **Shipway calls us on each change (webhook).** Minutes instead of an hour, but needs webhooks on the Shipway account and its
   payload is not documented; a missed call leaves the status stale. Can be added on top of 1 later.
3. **A direct API per courier** (our Delhivery connection, a Bluedart key...). A separate account and separate code per
   partner, which Shipway already does for us. Dropped.

## Shipway API (from its public docs, published 2021; check against the live account)
- `https://shipway.in/api/...`, JSON POST. Credentials go in every body: `username` (Shipway login) and `password` (the
  Licence key, panel: Settings > General Settings). Errors come back as HTTP 200 with `"status":"Failed"`.
- `authenticateUser`: test the credentials. `carriers` (GET): the courier list with each Carrier Id; response shape not
  documented, read it live.
- `pushOrders`: register up to 100 shipments at once: `carrier_id`, `awb` (the forwarding number), `order_id`, `first_name`,
  `last_name`, `email`, `phone`, `products` (max 35), `company` (max 35), optional `shipment_type` 1. "Record already exists"
  counts as registered.
- `getOrderShipmentDetails`: one `order_id` per call; returns `current_status_code`, `current_status`, `carrier`, `time`,
  `awbno`.
- Status codes used here: `DEL` Delivered; `RTO`, `RTD` returned; `CAN` cancelled; `LOST` lost; everything else (INT, OOD, UND,
  ONH, CNA, CRTA, ODA, NFI...) is shown only.
- **Warning.** Shipway's public Postman collection carries scripts that send each request, licence key included, to two
  unknown servers. Nobody should run it. If a real key was ever used with it, rotate the key in Shipway.

## Rules
- **Which shipments.** On an open office DRS row (`delivery_assignment`, not delivered) whose co-loader has a Shipway courier
  set, with a forwarding number, not cancelled. A co-loader with no Shipway courier (Anjani today) stays manual.
- **Co-loader master.** New optional "Shipway courier" on each co-loader, picked from Shipway's live courier list.
- **Settings.** Company admin enters the Shipway username and licence key once, with a Test button. The key is stored
  encrypted (`EncryptedStringConverter`) and never sent back to the browser; the screen only shows that a key is set.
- **Contact sent to Shipway (owner, 2026-12-14): the office's, never the receiver's.** `phone` and `email` are the delivery
  branch's (else the company's), so Shipway's own SMS/email/WhatsApp never reach our receivers. `first_name`/`last_name` are
  the receiver's name; `company` is our company name (35 characters).
- **Order id.** Our shipment number. One Shipway order per shipment; a new forwarding number on the same shipment is pushed
  again and the old one is no longer asked about.
- **Timer.** A job every 15 minutes registers new shipments (batches of 100) and asks about the ones checked more than an hour
  ago, oldest first, at most a few hundred calls per run. It stops asking once the shipment is delivered, returned, cancelled,
  taken off the DRS, or 30 days after it was registered.
- **Delivered (`DEL`).** Close the delivery through the normal delivery code, so history, commission and customer messages run
  as for any delivery. Receiver name "Delivered by <courier>", remarks "Updated from Shipway", time = Shipway's `time` when it
  can be read, else now. No photo: the office closing it without POD is recorded the way it already is for co-loaders.
- **Returned (`RTO`, `RTD`).** Start the return to the sender through the normal return code, once, with the reason "Returned
  by <courier> (Shipway)". The return then goes on as it does today.
- **Cancelled, Lost (`CAN`, `LOST`).** No status change; the shipment is flagged for staff on the DRS.
- **Everything else.** Saved and shown: partner status text, code and time, and when we last asked.
- **Staff first.** If staff already updated the shipment by hand, the job does nothing to it.
- **Failures.** Wrong credentials: the job stops for that company and Settings shows the error. One shipment refused by
  Shipway: its error is shown on that DRS row and it is tried again next run.

## Where it shows
- Shipment page: "Partner status: In transit, Pune hub (Bluedart), 2 h ago".
- DRS detail: a Partner status column for co-loader runs, and a Check now button per run (asks Shipway at once).
- Every automatic change is written to the shipment's history as done by "Shipway".

## Left to the builder
- Table and column names, the job's exact batch size, retries and timeouts.
- How the courier list is cached (it changes rarely).
- Mapping `time` formats Shipway returns.
