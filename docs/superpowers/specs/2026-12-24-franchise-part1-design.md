# Franchise module, part 1: from application to branch

Source: owner's list of 2026-12-24 and "Franchise module business plan" (PDF). Approved in chat on 2026-12-24.

**Goal:** an approved franchise application becomes a working branch with its login, PIN codes, services and cut-offs,
without retyping what the applicant already gave.

**Decisions (owner):**
- Owned by: Self (OCCPL) or Other (an outside owner). Website applications start as Other.
- Location tier: 1 Airport, 2 Metro, 3 Industrial belt. Staff choose it (some cities are in more than one tier).
- Three franchise types: Super (Hub), Booking (CP), Delivery (PDP). Old applications keep their type until staff change it.
- Approvals in order: Accounts, IT & Tech, Operation. Any one rejecting rejects the application.
- After approval staff assign PIN codes or areas; saving creates the branch and the owner's login.
- Every service at a PIN code has two cut-off times.

**Approach:** a set-up step on the approved application, reusing `BranchService.create` and `BranchPincodeMappingService`.
Not chosen: only saving PIN codes on the application (branch still typed by hand); a separate franchise entity beside
the branch (two records of the same office).

**PIN codes held by another branch.** `branch_pincode_mapping` allows one branch per PIN code and picks the delivery
branch, so it cannot hold a booking and a delivery franchise for one cluster (the plan's tier 2). Therefore:
- Delivery: mapped. One held by another branch stops the save, except when its own hub holds it: then it moves.
- Super: free ones are mapped; held ones stay with their branch.
- Booking: never mapped.
All of them are kept, with services and cut-offs, in `franchise_service_areas` (used by the franchise login, part 3).

**Not in part 1:** onboarding steps and website form changes (part 2), franchise login managing its PIN codes (part 3),
demand report (part 4). The public form API is unchanged: it still accepts five types and optional cut-offs, so the
live website keeps working.
