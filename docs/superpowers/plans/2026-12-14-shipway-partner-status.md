# Partner Status from Shipway Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Shipments on a co-loader DRS with a forwarding number get the partner's status from Shipway every hour; Delivered and
RTO update our shipment, everything else is shown.

**Architecture:** Shipway credentials reuse Courier Integrations (a new catalog entry, tracking only). A new
`forwarding.shipway` package holds the HTTP client, a `shipway_tracking` row per shipment, the status applier and a 15-minute
job. Delivered / RTO go through the existing `ShipmentService.deliver` / `returnToSender`, run as a "Shipway" system actor.

**Tech Stack:** Spring Boot 3, JPA, Flyway (MySQL 8.4), `RestClient`, JUnit 5 + Mockito + `MockRestServiceServer`;
Angular 19 standalone components + Vitest (courier-web).

**Spec:** `docs/superpowers/specs/2026-12-14-shipway-partner-status-design.md`

## Global Constraints
- Base URL from config `app.shipway.base-url`, default `https://shipway.in/api`; never a company field.
- Credentials: `username` + `licenceKey` (secret, encrypted, never returned, never logged). Body fields sent as `username` /
  `password`.
- Contact sent to Shipway is the office's: delivery branch phone/email, else the company's. Never the receiver's phone/email.
- `order_id` = our shipment number. `products` and `company` cut to 35 characters.
- Each shipment asked at most once an hour; job every 15 minutes; at most 300 status calls per company per run; push in
  batches of 100.
- Stop asking: delivered, RTO started, cancelled, removed from the DRS, or 30 days after registration.
- `DEL` → deliver; `RTO`, `RTD` → returnToSender once; `CAN`, `LOST` → flag only; all else → show only.
- Never act on a shipment staff already moved (not `OUT_FOR_DELIVERY`, or no longer on that co-loader assignment).
- Next Flyway migration: `V263`.

## Review Focus
- Forwarding number edited after registration: push the new one, stop asking about the old (test in Task 5).
- Staff delivered or returned it by hand before the job ran: job records the partner status and changes nothing (Task 4).
- Shipway answers HTTP 200 with `"status":"Failed"` (bad key): treated as an error, company paused, message saved (Tasks 2, 5).
- `time` missing or in an unknown format on `DEL`: delivered today, never a crash (Task 4).
- Co-loader's Shipway courier removed after registration: shipment stops being asked about, nothing else changes (Task 5).

---

### Task 1: Co-loader Shipway courier + `shipway_tracking` table

**Files:**
- Create: `src/main/resources/db/migration/V263__shipway_partner_status.sql`
- Modify: `src/main/java/com/courier/modules/manifest/domain/CoLoader.java`, `.../manifest/api/CoLoaderController.java`,
  the co-loader service it calls
- Create: `src/main/java/com/courier/modules/forwarding/shipway/domain/ShipwayTracking.java`,
  `ShipwayTrackingRepository.java`
- Test: `src/test/java/com/courier/modules/manifest/api/CoLoaderControllerShipwayTest.java`

**Interfaces:**
- Produces: `CoLoader.shipwayCarrierId: Integer`, `CoLoader.shipwayCarrierName: String`; `CoLoaderRequest` /
  `CoLoaderResponse` gain `Integer shipwayCarrierId, String shipwayCarrierName` (last components).
- Produces: `ShipwayTracking extends CompanyOwnedEntity` with `shipmentId UUID, awb String(80), carrierId Integer,
  orderId String(40), registeredAt Instant, pushError String(255), statusCode String(10), statusText String(255),
  statusAt Instant, checkedAt Instant, nextCheckAt Instant, outcome ShipwayOutcome (NONE, DELIVERED, RTO, FLAGGED),
  stoppedReason String(40)`; unique `(company_id, shipment_id)`.
- Produces: `ShipwayTrackingRepository.findByShipmentIdWithinCompany(UUID, UUID): Optional<ShipwayTracking>`,
  `findByShipmentIdIn(Collection<UUID>): List<ShipwayTracking>`, `findDue(UUID companyId, Instant now, Pageable)` (stoppedReason null,
  registeredAt not null, nextCheckAt <= now, order by nextCheckAt).

- [ ] **Step 1: Write the failing test** `putStoresShipwayCourier`: PUT `/api/v1/co-loaders/{id}` with
  `shipwayCarrierId: 3, shipwayCarrierName: "Bluedart"` returns both; a later PUT with `null` clears both.
- [ ] **Step 2: Run** `./mvnw -o -q test -Dtest=CoLoaderControllerShipwayTest` — Expected: FAIL (unknown property).
- [ ] **Step 3: Migration V263**: `co_loaders` + `shipway_carrier_id INT NULL`, `shipway_carrier_name VARCHAR(80) NULL`;
  `shipway_tracking` as above (BINARY(16) ids, `created_at`/`updated_at`/`deleted`/`version` as `CompanyOwnedEntity` needs),
  index `(company_id, stopped_reason, next_check_at)`. Entity, repository, request/response fields.
- [ ] **Step 4: Run** the test and `./mvnw -o -q test -Dtest='*CoLoader*'` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(shipway): co-loader Shipway courier and tracking table (V263)`

### Task 2: Shipway connection (catalog entry, credentials, HTTP client)

**Files:**
- Modify: `.../customerportal/integrations/application/CourierCatalog.java` (add `SHIPWAY`),
  `CourierCredentials.java` (add `shipway(UUID)`), `CourierIntegrationService.java` (`test` falls back to an
  `IntegrationConnectionTester` bean when no `CourierProviderAdapter` has the code)
- Create: `.../integrations/application/IntegrationConnectionTester.java`
- Create: `src/main/java/com/courier/modules/forwarding/shipway/infrastructure/ShipwayClient.java`,
  `ShipwayProperties.java`, `ShipwayConnectionTester.java`
- Test: `src/test/java/com/courier/modules/forwarding/shipway/infrastructure/ShipwayClientTest.java`

**Interfaces:**
- Produces: catalog `new Provider("SHIPWAY", "Shipway (tracking)", true, "Tracks shipments handed to co-loaders (Bluedart,
  Delhivery and more) by their forwarding number. Panel: Settings → General Settings → UserName and Licence Key.",
  List.of(new Field("username", "User name", false, true, ...), new Field("licenceKey", "Licence key", true, true, "Stored encrypted; never shown again.")))`.
- Produces: `record ShipwayAccount(boolean enabled, String username, String licenceKey)`;
  `CourierCredentials.shipway(UUID companyId): ShipwayAccount` (no environment fallback; not saved → disabled).
- Produces: `interface IntegrationConnectionTester { String code(); ConnectionTest testConnection(UUID companyId); }`.
- Produces (`ShipwayClient`): `ConnectionTest authenticate(ShipwayAccount)`; `List<Carrier> carriers(ShipwayAccount)` with
  `record Carrier(int id, String name)`; `List<PushResult> push(ShipwayAccount, List<PushOrder>)` (≤100) with
  `record PushOrder(String orderId, int carrierId, String awb, String firstName, String lastName, String email, String phone, String products, String company)`
  and `record PushResult(String orderId, boolean ok, String message)`; `Track track(ShipwayAccount, String orderId)` with
  `record Track(String code, String text, String carrier, String time, String awb)`; all failures throw
  `ShipwayException(String message, boolean credentials)`.

- [ ] **Step 1: Write the failing tests** with `MockRestServiceServer`:
  `authenticateFailedBodyIsNotOk` (HTTP 200 `{"status":"Failed","msg":"Invalid Email address or Password"}` → `ok()==false`, message kept);
  `pushSendsUsernamePasswordAndOrders` (body has `username`, `password`=licence key, `shipments[0].order_id`, `carrier_id`, `awb`);
  `pushRecordAlreadyExistsCountsAsOk`; `trackReadsCurrentStatusCode` (sample from spec → `code=="NFI"`, `carrier=="Bluedart"`);
  `trackFailedCredentialsThrowsCredentialsException`; `carriersParsesIdAndName` (accepts `carrier_id`/`id` and `name`/`carrier_name`);
  `licenceKeyNeverInExceptionMessage`.
- [ ] **Step 2: Run** `./mvnw -o -q test -Dtest=ShipwayClientTest` — Expected: FAIL (classes missing).
- [ ] **Step 3: Implement** client with `RestClient` (10 s connect/read timeouts), catalog entry, credentials, tester,
  `test()` fallback. The carriers response shape is undocumented: parse leniently and log the top-level keys once if empty.
- [ ] **Step 4: Run** the test plus `./mvnw -o -q test -Dtest='*CourierIntegration*'` — Expected: PASS.
- [ ] **Step 5: Commit** `feat(shipway): Shipway connection in Courier Integrations`

### Task 3: Shipway system actor

**Files:**
- Create: `src/main/java/com/courier/modules/forwarding/shipway/application/ShipwayActor.java`
- Test: `.../forwarding/shipway/application/ShipwayActorTest.java`

**Interfaces:**
- Produces: `<T> T ShipwayActor.run(UUID companyId, Supplier<T> action)` — `CompanyContext.runAs` + a scoped
  `SecurityContext` holding `AuthenticatedUser(SHIPWAY_USER_ID, companyId, "shipway@system", Set.of(Roles.COMPANY_ADMIN), "shipway")`
  (same shape as `PublicRateService`), restored afterwards. `SHIPWAY_USER_ID = UUID.fromString("00000000-0000-0000-0000-00000000a5a7")`.

- [ ] **Step 1: Test** `runsWithCompanyAndRestoresContext`: inside, `SecurityUtils.requireCurrentUser().email()=="shipway@system"`
  and `CompanyContext.requireCompanyId()==companyId`; after, the previous context is back (also when the action throws).
- [ ] **Step 2: Run** — FAIL. **Step 3: Implement.** **Step 4: Run** — PASS.
- [ ] **Step 5: Commit** `feat(shipway): system actor for automatic updates`

### Task 4: Status applier

**Files:**
- Create: `.../forwarding/shipway/application/ShipwayStatusApplier.java`
- Test: `.../forwarding/shipway/application/ShipwayStatusApplierTest.java`

**Interfaces:**
- Consumes: `ShipwayTracking`, `ShipwayClient.Track`, `ShipmentService.deliver(UUID, DeliverCommand)`,
  `ShipmentService.returnToSender(UUID, String)`, `ShipmentService.getDeliveryAssignment(UUID)`.
- Produces: `void apply(ShipwayTracking t, Track track, String courierName, Instant now)` — always saves code/text/statusAt/
  checkedAt and `nextCheckAt = now + 1h`; then acts per Global Constraints only if the shipment is `OUT_FOR_DELIVERY` and its
  assignment's `coLoaderId` still matches and is not delivered. Sets `outcome` and `stoppedReason`
  (`DELIVERED`, `RTO`, `FLAGGED`, `STAFF_UPDATED`).
- Delivered command: `new DeliverCommand("Delivered by " + courierName, "Updated from Shipway: " + text, null, null, null, null,
  DeliveryProof.DROP, deliveredOn, null, null)` where `deliveredOn` = date of `time` parsed as `yyyy-MM-dd HH:mm:ss`, `dd-MM-yyyy HH:mm`
  or ISO, in Asia/Kolkata; unparseable → null (today).
- RTO reason: `"Returned by " + courierName + " (Shipway)"`.

- [ ] **Step 1: Tests** (Mockito on `ShipmentService`): `delCallsDeliverWithPartnerDate` (`time "2026-12-13 15:20:00"` → `deliveredOn 2026-12-13`);
  `delWithBadTimeDeliversToday` (`deliveredOn == null`); `rtoCallsReturnToSenderOnce`; `rtdAfterRtoDoesNothing`;
  `canAndLostFlagOnly`; `intOnlySavesText` (no service call, `stoppedReason == null`);
  `alreadyDeliveredByStaffStopsWithStaffUpdated`; `reassignedToAnotherCoLoaderStops`;
  `deliverRefusedKeepsTextAndRetries` (BusinessRuleException → `outcome NONE`, `pushError` holds message, no stop).
- [ ] **Step 2: Run** `./mvnw -o -q test -Dtest=ShipwayStatusApplierTest` — FAIL.
- [ ] **Step 3: Implement** (each shipment in its own transaction via `ShipwayActor.run`).
- [ ] **Step 4: Run** — PASS. **Step 5: Commit** `feat(shipway): apply partner status to shipments`

### Task 5: Sync service and job

**Files:**
- Create: `.../forwarding/shipway/application/ShipwaySyncService.java`, `ShipwaySyncJob.java`
- Modify: `DeliveryAssignmentRepository` — `findOpenCoLoaderForwarded(UUID companyId)`: assignments not delivered, `coLoaderId`
  not null, shipment `forwarderNumber` not null, shipment not cancelled
- Test: `.../forwarding/shipway/application/ShipwaySyncServiceTest.java`

**Interfaces:**
- Consumes: Tasks 1–4.
- Produces: `int syncCompany(UUID companyId, Instant now)` (register new/changed, then ask due ones, ≤300 calls);
  `int checkDrs(UUID companyId, String drsNumber, Instant now)` (asks every row of one DRS now, for Check now);
  job `@Scheduled(fixedDelayString = "${app.shipway.job-delay-ms:900000}", initialDelayString = "300000")` loops companies whose
  Shipway integration is enabled; one company's failure never stops the others.
- Registration rules: co-loader has `shipwayCarrierId`; no row, or row with a different `awb` → upsert row (new awb, clear status,
  `registeredAt` null) and push. Push contact per Global Constraints. Push success → `registeredAt = now`, `nextCheckAt = now`.
- Stop rules: co-loader lost its carrier → `stoppedReason NO_COURIER`; `registeredAt` older than 30 days → `EXPIRED`;
  assignment gone or delivered → `STAFF_UPDATED`.
- Credentials failure (`ShipwayException.credentials()`): stop the run for that company, save message on the integration's
  `lastTestOk=false`, `lastTestMessage`.

- [ ] **Step 1: Tests**: `registersNewRowWithOfficeContactNotReceiver` (push phone/email = branch's, never receiver's);
  `changedForwardingNumberRepushes`; `asksOnlyDueRowsOldestFirstCappedAt300`; `stopsWhenCourierRemoved`;
  `stopsAfter30Days`; `credentialFailureStopsCompanyAndMarksIntegration`; `oneCompanyFailingDoesNotStopNext`;
  `checkDrsAsksEveryRowNow`.
- [ ] **Step 2: Run** — FAIL. **Step 3: Implement.** **Step 4: Run** `./mvnw -o -q test -Dtest='Shipway*'` — PASS.
- [ ] **Step 5: Commit** `feat(shipway): hourly partner status job`

### Task 6: API — carriers, Check now, partner status in responses

**Files:**
- Create: `.../forwarding/shipway/api/ShipwayController.java`
- Modify: `.../shipment/api/dto/ShipmentResponse.java` + `ShipmentMapper` (new last component `PartnerStatus partnerStatus`),
  `.../shipment/api/dto/DrsShipmentRowResponse.java` (same) and where rows are built
- Create: `.../shipment/domain/PartnerStatusPort.java` (shipment module reads, shipway module implements; no reverse import)
- Test: `.../forwarding/shipway/api/ShipwayControllerTest.java`, extend the existing mapper test

**Interfaces:**
- Produces: `GET /api/v1/shipway/carriers` (COMPANY_ADMIN) → `[{id, name}]`, cached 1 h per company;
  `POST /api/v1/shipway/check?drsNumber=DRS000123` (COMPANY_ADMIN, BRANCH_MANAGER, OPERATOR) → `{asked: n}`.
- Produces: `record PartnerStatus(String courier, String code, String text, Instant at, Instant checkedAt, String outcome, String error)`;
  `PartnerStatusPort.forShipments(Collection<UUID>): Map<UUID, PartnerStatus>`; null when not tracked.

- [ ] **Step 1: Tests**: `carriersNeedsCompanyAdmin`; `carriersWithoutIntegrationSaysConnectFirst` (400, "Connect Shipway in Courier Integrations first.");
  `checkNowReturnsCount`; mapper `partnerStatusNullForUntracked`, `partnerStatusFilledWhenTracked`.
- [ ] **Step 2: Run** — FAIL. **Step 3: Implement.** **Step 4: Run** the full suite `./mvnw -o -q test` — PASS.
- [ ] **Step 5: Commit** `feat(shipway): carriers list, Check now and partner status in responses`; update `MEMORY/CHANGELOG.md`
  and `MEMORY/AI_CONTEXT.md` (next migration V264) in the same commit.

### Task 7: Web (courier-web, own branch `feat/shipway-partner-status`)

**Files:**
- Modify: `src/app/features/manifest/co-loader.service.ts`, `co-loaders.ts` (Shipway courier select, loaded from
  `/shipway/carriers`; hidden with a hint "Connect Shipway in Courier Integrations" when that call returns 400)
- Modify: `src/app/features/reports/drs-detail.ts` (Partner status column when any row has `partnerStatus`; "Check now" button for
  co-loader runs calling `POST /shipway/check`, then reload)
- Modify: `src/app/core/models/shipment.model.ts`, `src/app/features/shipment/shipment-view.ts` (line `data-partner-status`:
  "Partner status: {text} ({courier}), {relative checkedAt}"; red note when `outcome == 'FLAGGED'`)
- Test: `co-loaders.spec.ts`, `drs-detail.spec.ts`, new `shipment-view.partner-status.spec.ts`

- [ ] **Step 1: Tests**: co-loader form sends `shipwayCarrierId`/`shipwayCarrierName`; DRS shows Partner status column and Check
  now posts the DRS number; shipment view shows the line and the flagged note; Courier Integrations shows a Shipway card from the
  server list (no code change, assert by fixture).
- [ ] **Step 2: Run** `npx vitest run <specs>` — FAIL. **Step 3: Implement.** **Step 4: Run** specs + `npx ng build --configuration development` — PASS.
- [ ] **Step 5: Commit** `feat(shipway): co-loader courier picker, partner status on DRS and shipment`
