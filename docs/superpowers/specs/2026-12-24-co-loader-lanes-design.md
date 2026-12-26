# Co-loader lanes

From the franchise business plan (slides 15 and 16): one primary and one backup co-loader per hub-to-hub lane, agreed terms, five
trial trips before live, a scorecard, and "Coloader route confirmed" as part of a franchise's go-live.

## A lane

- `co_loader_lanes` (V299): from hub, to hub, type (AIRPORT, METRO, INDUSTRIAL), status, the day trial trips count from. One lane
  per direction.
- `co_loader_lane_options`: PRIMARY and BACKUP, each with rate (per kg or per trip), minimum kg, transit days, departure time and
  days, liability.
- TRIAL, LIVE, PAUSED. Going live needs a primary, a backup, both active, and five trips on the lane received at the far hub.
  Trips of either co-loader count.
- A new primary that was not on the lane already puts it back on trial from that day. Swapping primary and backup does not.
- The rate here is the agreed term. Trips are still priced from the approved rate card in Vendor Billing, and the page says when a
  co-loader has none.

## Trips and scorecard

Read live from manifests between the two hubs run by the lane's co-loaders. Nothing extra to enter.

- Left on time: within 30 minutes of the agreed time, for that departure.
- Arrived on time: the first parcel received within the transit days. A trip not received after that counts as late.
- A parcel has already left its manifest when it comes in at a hub on its way, so its arrival is the first history row after it was
  dispatched, not one naming the manifest.
- Short: not scanned a day after the vehicle came in, or reported short or missing at the hub.
- Damaged: damage exceptions raised at the receiving hub.
- Claims: debit notes on the trip's cost line, except rejected ones.

## Who sees what

- Company admin manages lanes. Rates, liability, claims and the rate card warning are for a company admin only.
- Branch and hub managers can read lanes, times and scores.
- A franchise's go-live step lists the lanes into its hub. This informs; it does not block go-live.
- The PIN code demand report shows the hub of the nearest branch and whether a live lane reaches it.

## Not in this part

Choosing the co-loader automatically at dispatch, and handing a shipment to another carrier when no branch serves the PIN code.
