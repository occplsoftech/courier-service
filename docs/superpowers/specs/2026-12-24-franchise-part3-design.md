# Franchise module, part 3: the franchise keeps its own PIN codes

Source: "Franchise module business plan" (PDF), software phase: "Franchise logs in. Reviews pincodes, adds more, picks products.
Sets cut-offs per pincode and product, by the franchise itself." Started on the owner's word, 2026-12-24.

**Goal:** a franchise's manager signs in and keeps its PIN codes, the services at each, and their two cut-off times.

**Decisions:**
- Changes count at once, without an approval, as the plan says. The office sees each on the application's timeline.
- A franchise can add only what does not take delivery from another branch: DELIVERY needs a free PIN code, SUPER takes the
  free ones and leaves the rest, BOOKING is never mapped. Its own hub's PIN codes move only when the office does it.
- A franchise cannot remove a PIN code, because then nobody would deliver there. The office can, on the same page.
- For branches made from a franchise application only.

**Approach:** the same `franchise_service_areas` rows part 1 writes; no migration. Only what changed is sent, so two people
working on different PIN codes do not undo each other, and an out-of-date page is told to reload.
Not chosen: change requests with an approval (the plan gives this to the franchise); opening the office's mapping page to branch
managers (it has no services or cut-offs and can remove PIN codes).

**Not in part 3:** using cut-offs in booking or delivery promises; the demand report (part 4).
