# Franchise module, part 4: monthly demand for PIN codes we do not serve

From the business plan's "Demand loop": log every miss, rank by month, check who could serve it, switch on from the 1st of next
month and tell the branch, otherwise keep watching.

## Logging a miss

- `PincodeDemandLog` writes `pincode_demand_hits` (V297): company, India date, PIN code, area, product, source, asker, customer,
  user, branch. Unique per company, day, PIN code, asker, product and area, so repricing does not add rows.
- The asker is the customer when known, else the signed-in user, else a website visitor. A visitor id is a hash of the address
  with a key made anew at each start: no address is stored, and one visitor may count again after a restart.
- A clerk's own row gives way to the customer's row for the same PIN code and day (area picked first, priced later).
- It runs in its own transaction and never fails the caller.
- Where: the area check in booking, booking freight, the all-services calculator, zone tariff quotes, the customer portal, the
  partner API and the website calculator. One service being off counts only when that service was asked for, or when nothing else
  could be offered.
- `unserviceable_requests` (V166) stays as the all-time total.

## Report and decision

- `GET /api/v1/pincode-demand?month=2026-12`: company admin, branch manager and hub manager. A request is one asker on one day.
  Ranked by requests, then different customers. State is worked out live from Masters: not on file, off, partly off, served.
- "Who could deliver" is the active branch delivering nearest: same taluka first, else same district, by nearest PIN code number.
  The masters hold no map positions, so this is a guide, not a distance.
- Who asked, switching on, watching and undoing are for a company admin only.
- Switching on needs a PIN code in Masters that is off, and an active branch that delivers. A PIN code already with a branch stays
  with it. The plan starts on the 1st of next month.
- `PincodePlanJob` runs daily at 00:05 India time, does every plan due by then, gives the PIN code to the branch and tells its
  managers. One that cannot be done is marked FAILED with the reason.
- The PIN code master is shared by all companies, so switching one on applies to all of them, as "Turn on" already does.

## Not in this part

Co-loader routes and handing a shipment to another carrier when no branch serves the PIN code.
