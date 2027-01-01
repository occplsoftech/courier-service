# ODA charges

The charge for delivering to (or collecting a reverse pickup from) an out-of-delivery-area pincode, by the pincode's distance and the
chargeable weight. Module `com.courier.modules.oda`; staff app page **ODA Charges**.

## Rates

`oda_rate_cards`: one live row per company, customer (NULL = the company) and service type (NULL = all). `mode`:

| Mode | Meaning |
|---|---|
| TABLE | own table: `{distances:[50,100,null], weights:[20,null], rates:[["300","7/kg min 500"],...]}`; the last slab is open |
| PERCENT | the company's rate for the service + or - `percent` |
| COMPANY | the company's rate, for a service set apart from the customer's all-services card |
| NONE | never charged |

Order: customer + service, customer all services, company + service, company all services. The company only has TABLE.

Excel (`GET /excel`, `?template=true` for the same sheet without amounts; tables without any amount are skipped on upload): the download lists every active business customer, those without a card as "Same as company". An upload counts and saves only what
differs; "Same as company" for all services removes the customer's card. Customers not in the file stay as they are.

## Charging

`OdaChargeService.charge` is the one place; booking, edit, recalculation, both calculators, the portal and the website call it.

- Empty result = no ODA rates are set up: the rate card's own ODA charge stays. Otherwise its amount, also zero, replaces it.
- Pincode: the delivery one; on a reverse pickup (Reverse Shipment, or the Reverse Pick Up service) the pickup one.
- Charged only when the pincode is ODA for the service's network. Documents never, also when no ODA
  rates are set up: the rate card's own ODA charge is dropped too, and so is a typed one (owner, 2026-12-31; FOV likewise).
- ODA pincode without `distance_km`: zero, with a note. The Pincode Master Sheet lists them.
- Per-kg rates use the chargeable weight, a part of a kg counted as a full one. GST is added with the freight's.

## Bookings made before the rates

Never changed on their own. Recalculate Charges does it, per customer and period: "ODA only" (`ShipmentService.recalculateForOda`)
moves only ODA, its GST and the rounding; "Everything" prices freight and the other charges again too; "Weight round-off only" never
adds ODA. A fuel surcharge that is a percentage of the total does not follow under "ODA only".

## Data

`R__oda_charges.sql` is repeatable and guarded so it does not depend on the merge order of numbered migrations. It writes the pincode
data only while `backup_20261229_pincode_oda` is empty, so changing the file later never overwrites edits; new carrier data needs a new
migration.
