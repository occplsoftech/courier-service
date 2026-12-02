# OCCPL Partner API — integration guide

For a business customer's own system (e.g. GrandSpeed): book shipments and get the AWB at once, read your rates and
serviceable pincodes, track, cancel and print labels; receive a status update on every change, with the POD when delivered.

- **Base URL:** `https://courier.dev.occplsoftech.com/api/partner/v1`
- **Format:** JSON in and out (UTF-8). Every answer is `{ "success": true|false, "message": "...", "data": ... }`; an error
  also carries `errorCode`.
- **Payment:** every booking is on credit, billed to your account at your rates.
- **Pickup:** every booking is picked up from / booked at OCCPL's Shaniwarpeth Pune hub.
- **AWB:** your own series, e.g. `GS0001-000001`, returned when you book.

---

## 1. Keys and signing

OCCPL gives you an **Access Key** (`ak_…`) and a **Secret Key** (`sk_…`), once. Keep the secret on your server only.
There is no login: every call carries three headers.

| Header | Value |
|---|---|
| `X-Access-Key` | your access key |
| `X-Timestamp` | the current time in Unix **seconds** (must be within 5 minutes of ours) |
| `X-Signature` | lowercase hex of `HMAC-SHA256(secretKey, stringToSign)` |

```
stringToSign = X-Timestamp + "\n" + METHOD + "\n" + path (with ?query, if any) + "\n" + body
```

- `METHOD` in capitals (`GET`, `POST`).
- `path` starts with `/api/partner/v1`, e.g. `/api/partner/v1/serviceability?pincode=462001`.
- `body` is exactly the bytes you send (empty string for a GET).
- The secret itself is never sent. A wrong signature, an unknown or revoked key, or a timestamp more than 5 minutes off
  answers **401**.

**Node.js**
```js
const crypto = require('crypto');
function headers(method, path, body = '') {
  const ts = Math.floor(Date.now() / 1000).toString();
  const sig = crypto.createHmac('sha256', process.env.OCCPL_SECRET)
    .update(`${ts}\n${method}\n${path}\n${body}`).digest('hex');
  return { 'X-Access-Key': process.env.OCCPL_ACCESS_KEY, 'X-Timestamp': ts, 'X-Signature': sig, 'Content-Type': 'application/json' };
}
```

**Python**
```python
import hashlib, hmac, time
def headers(method, path, body=''):
    ts = str(int(time.time()))
    sig = hmac.new(SECRET.encode(), f'{ts}\n{method}\n{path}\n{body}'.encode(), hashlib.sha256).hexdigest()
    return {'X-Access-Key': ACCESS_KEY, 'X-Timestamp': ts, 'X-Signature': sig, 'Content-Type': 'application/json'}
```

**Check your signing:** `GET /ping` answers `"Signature OK"`.

---

## 2. Pincodes and rates

### `GET /serviceability?pincode=462001`
```json
{ "pincode": "462001", "serviceable": true, "city": "Bhopal", "district": "Bhopal", "zone": "REST_OF_INDIA",
  "services": [ { "code": "SURFACE", "name": "Surface", "packageType": "NON-DOC", "document": false,
                  "serviceable": true, "oda": false, "tatHours": 96 } ] }
```
`serviceable: false` comes with a `reason` (not in your serviceable area, not serviceable, unknown pincode).
Use `services[].code` as `service` and `packageType` as `packageType` when you book.

### `GET /pincodes?page=0&size=500`
Your serviceable pincodes, by pincode (size up to 2000): `{ "pincodes": [ { "pincode", "city", "district", "state", "oda", "zone" } ], "page", "size", "total" }`.

### `GET /rates/cards`
Your rate cards, zone to zone: `[ { "code", "fromZone", "effectiveFrom", "gstPercent", "volumetricDivisor", "lanes": [ { "toZone", "service", "packageType", "slabs": [ { "fromKg", "toKg", "rateType", "rate", "stepKg" } ] } ], "charges": [ { "code", "name", "method", "value", "min", "max" } ] } ]`.

### `POST /rates/quote`
```json
{ "deliveryPincode": "462001", "service": "SURFACE", "packageType": "NON-DOC", "pieces": 1, "weightKg": 2,
  "lengthCm": 30, "widthCm": 20, "heightCm": 10, "declaredValue": 1500 }
```
Answers exactly what booking it costs (nothing is booked):
`{ "freight": 300.00, "fuel": 0.00, "oda": 0.00, "insurance": 0.00, "otherCharges": 0.00, "gst": 54.00, "roundOff": 1.00, "total": 355.00, "chargeableWeightKg": 2.0 }`.

---

## 3. Booking

### `POST /shipments`
```json
{
  "orderNumber": "GS-ORD-10045",
  "service": "SURFACE",
  "packageType": "NON-DOC",
  "consignee": { "name": "Ravi Kumar", "phone": "9890011223", "address": "12 MP Nagar, Zone 2", "pincode": "462001" },
  "parcel": { "pieces": 1, "weightKg": 2, "lengthCm": 30, "widthCm": 20, "heightCm": 10,
              "declaredValue": 1500, "description": "Spare parts" },
  "invoice": { "number": "INV-778", "date": "2026-12-02", "value": 1500, "ewayBillNumber": null },
  "sender": { "name": "GrandSpeed Pune", "phone": "9822000000", "address": "…", "pincode": "411002" },
  "remarks": "Fragile"
}
```
- Required: `orderNumber` (your own, up to 60 letters/digits/`. _ / # -`), `service`, `consignee` (all four fields),
  `parcel.weightKg`, `parcel.declaredValue`.
- `sender` is optional (your account's name, phone and address are used); `invoice` is needed above the e-way bill limit.
- Answer **201**:
```json
{ "awb": "GS0001-000045", "orderNumber": "GS-ORD-10045", "created": true, "status": "BOOKED",
  "bookedAt": "2026-12-02T10:15:00Z", "charges": { "freight": 300.00, "gst": 54.00, "total": 355.00, … } }
```
- **Safe to retry:** the same `orderNumber` again answers **200** with the same AWB and `"created": false` — never a
  second booking.
- A pincode outside your serviceable area, an unknown service, a missing field: **400** with the reason in `message`.

### `POST /shipments/bulk`
`{ "shipments": [ …up to 100 bookings… ] }` → one row per shipment: `{ "index", "orderNumber", "ok", "awb", "created", "error", "charges" }`.
A row that fails does not stop the others.

### `GET /shipments/{awb}/label`
The shipping label, PDF, 4 × 6 inch, with the AWB as a Code 128 barcode.

### `POST /shipments/{awb}/cancel`
`{ "reason": "Order cancelled by buyer" }` — only before the shipment leaves the pickup hub.

---

## 4. Tracking

`GET /shipments/{awb}` or `GET /shipments?orderNumber=GS-ORD-10045`:
```json
{ "awb": "GS0001-000045", "orderNumber": "GS-ORD-10045", "status": "DELIVERED", "statusDescription": "Delivered",
  "consigneeName": "Ravi Kumar", "deliveryPincode": "462001", "pieces": 1, "weightKg": 2, "charges": { … },
  "events": [ { "event": "BOOKED", "description": "Booked", "at": "…", "location": "Pune" }, … ],
  "pod": { "receiverName": "Ravi Kumar", "receiverRelation": "Self", "deliveredAt": "…", "files": [ "https://…" ] } }
```
`GET /shipments/{awb}/pod` gives the POD alone. POD file links work for 7 days; ask again for fresh ones.

### Status codes
| Code | Meaning |
|---|---|
| `BOOKED` | Booked |
| `MANIFESTED` | Packed on a manifest to the next hub |
| `IN_TRANSIT` | In transit |
| `REACHED_HUB` | Reached a hub / branch |
| `OUT_FOR_DELIVERY` | Out for delivery |
| `DELIVERY_FAILED` | Delivery attempt failed (the reason is in `description`) |
| `DELIVERED` | Delivered (with POD) |
| `RTO_INITIATED` · `RTO_IN_TRANSIT` · `RTO_DELIVERED` | Return to origin started · on the way back · returned |
| `CANCELLED` | Cancelled |
| `POD_UPLOADED` | (updates only) a POD file was added after delivery |

---

## 5. Status updates to your system (webhooks)

Give OCCPL an **https** URL. On every change we `POST` to it:

```json
{ "eventId": "0b9c…", "event": "DELIVERED", "description": "Delivered", "occurredAt": "2026-12-02T14:21:08Z",
  "sequence": 6, "awb": "GS0001-000045", "orderNumber": "GS-ORD-10045", "status": "DELIVERED", "location": "Bhopal",
  "remarks": "Delivered to Ravi Kumar",
  "pod": { "receiverName": "Ravi Kumar", "deliveredAt": "2026-12-02T14:21:08Z", "files": [ "https://…" ] } }
```

Headers: `X-OCCPL-Event`, `X-OCCPL-Event-Id`, `X-OCCPL-Timestamp`, `X-OCCPL-Signature`.

**Check every update is from OCCPL** with the signing secret OCCPL gives you (`whsec_…`):
```
expected = lowercase hex HMAC-SHA256(signingSecret, X-OCCPL-Timestamp + "\n" + rawBody)
```
Compare with `X-OCCPL-Signature` (constant-time), and refuse a timestamp more than 5 minutes old.

- Answer **2xx** within 15 seconds. Anything else is retried after 1 min, 5 min, 15 min, 1 h, 6 h and 24 h.
- The same update can arrive twice: use `eventId` to ignore a repeat.
- Updates can arrive out of order: keep the highest `sequence` per AWB and ignore a lower one.
- OCCPL can send a test (`"event": "TEST"`) from its side to check your URL.

---

## 6. Errors
| HTTP | When |
|---|---|
| 400 | A field is missing or wrong; `message` says which |
| 401 | Signature, key or timestamp not accepted |
| 403 | API access is switched off for your account |
| 404 | No such AWB / order for your account |
| 422 | A business rule (e.g. cannot cancel after it left the hub) |
| 5xx | Our side; retry later (bookings are safe to retry with the same `orderNumber`) |
