# Partner carrier for PIN codes we do not serve

From the franchise business plan, page 19: own network first; where it does not deliver, a partner carrier under our brand.

## Decisions

- Offered only where no active service of ours delivers, on Cash and Credit Shipment. Quick Booking and Shipment Booking point there.
- Connected couriers (Courier Integrations) are the switch; there is no new company setting.
- The customer's price is the courier's price before tax plus the existing markup rule, never below the minimum profit in Settings.
- The price shown is stored and booked, so a courier's price change between the two never reaches the customer.
- One shipment number and one tracking page: the courier's AWB is attached when the hub forwards the parcel.
- To Pay is refused, as a courier cannot collect our freight. COD is priced and collected by the courier.
- Every such booking is logged as demand, so the PIN code can still be planned for activation.

## Approaches considered

1. **Quote at booking, hand over at the hub (chosen).** Uses the forwarding that exists; nothing to undo at the courier if the parcel
   never arrives at the hub.
2. Book with the courier straight away. Needs a cancel at the courier for every changed or cancelled booking, and an outside call
   inside the booking.

## Not included

Automatic hand-over at the hub, and matching the courier's COD remittance and return charges to our books.
