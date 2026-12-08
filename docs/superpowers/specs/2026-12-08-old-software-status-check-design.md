# Old Software Status Check

**Why.** Both systems run side by side. Company admins need to upload the old software's shipment export and see which shipments
we have, which we do not, and where the status differs, and bring ours up to date in one go.

**Goals.** One upload, a check that saves nothing, then Apply. Every row lands in one group: Status changed, Same status,
Needs review, Not found, Error. Filter by group and download the list.

**Non-goals.** Adding shipments (that is Import Old Shipments). Moving money. Messaging customers.

## Approaches
1. **Separate screen and endpoints, sharing the import's sheet reader and status words (chosen).** Cannot add a shipment by
   mistake, and needs only Order ID and Status. Costs one more menu item.
2. A "status only" option in Import Old Shipments. Less code, but forgetting the option adds the missing shipments.

## Rules agreed
- Order ID is matched to our shipment number, tracking number or old Order ID.
- Statuses only move forward: Booked, In-scanned, Out for delivery, Delivered. The sheet behind us: Needs review.
- On a load sheet, in transit, returned, cancelled, delivered or forwarded here and different in the sheet: Needs review.
- Company admins only. Each change is written to the shipment's history.

## Added while building (builder's calls)
- Booked here with COD / To Pay: Needs review. The collection is only posted by the normal screens.
- Booked here and cancelled in the sheet: Needs review. The normal cancel also handles the payment.
- Being returned to the sender, or a courier hand-over started: Needs review.
- The POD of a shipment booked here is not marked approved, so approving it later still credits its delivery commission.
- A number that is in the sheet more than once: every one of its rows is an Error, so neither status wins by chance.
- The branch is the shipment's own delivery branch, else the sheet's Branch when it matches ours by name (the other way round
  for imported shipments, as in the import). With neither: Needs review.
