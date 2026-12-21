# Push notifications (FCM) — `modules/push`

Phone push to company users through Firebase Cloud Messaging (HTTP v1). First use: **"New DRS assigned"** to a
delivery boy's Saarthi app (QA IS019, 2026-12-21). Off until a Firebase service-account key is configured.

## Pieces

- **Table** `user_device_tokens` (V281): company_id, user_id, token (unique, ASCII), platform ANDROID/IOS, app,
  last_seen_at, base-entity columns. Native upsert (`INSERT … ON DUPLICATE KEY UPDATE`): a token registered again moves
  to the new user/company and is revived if soft-deleted.
- **API** (any signed-in user, own tokens only):
  - `POST /api/v1/me/devices {token, platform, app?}` — after login and on FCM token refresh.
  - `DELETE /api/v1/me/devices/{token}` — on logout (soft delete, idempotent).
- **Port** `push.domain.PushSender`; adapters `FcmPushSender` (JDK HttpClient + RS256 JWT signed with `java.security`;
  no Google library) and `NoOpPushSender` (logs at debug). `PushSenderConfig` picks one at startup.
- **Event** `shipment.application.event.DrsAssigned(companyId, deliveryUserId, drsNumber, shipmentCount, assignedBy)`,
  published by `ShipmentServiceImpl.startDrs` (every office "assign out for delivery", incl. the status override) and
  `addToDrs`, once per batch, only when ≥1 shipment went out, a delivery boy is named, and he is not the caller.
  Not published by `startOwnDrs` ("Make my DRS") nor by the legacy import/status-check.
- **Listener** `DrsAssignedPushListener` — `@TransactionalEventListener(AFTER_COMMIT)` + `@Async("pushExecutor")`
  (1–4 threads, queue 500, drops when full). Title "New DRS assigned", body "`<drsNumber> · N shipments`",
  data `{type: DRS_ASSIGNED, drsNumber}`, Android channel `drs_assigned`, priority HIGH. A 404 / `UNREGISTERED` / 400
  "registration token" answer soft-deletes that token; other failures are logged and the push is lost.

## Turning it on (server)

1. Firebase console → Project settings → Service accounts → **Generate new private key** (JSON). Keep it secret; it
   is not committed anywhere.
2. Copy it to the server, e.g. `/opt/occpl/secrets/fcm-service-account.json` (`chmod 600`).
3. Mount it into the backend container and point the env var at it (in the deploy compose / `.env`, which live outside
   this repo):
   ```yaml
   backend:
     environment:
       FCM_CREDENTIALS_FILE: /run/secrets/fcm-service-account.json
     volumes:
       - /opt/occpl/secrets/fcm-service-account.json:/run/secrets/fcm-service-account.json:ro
   ```
4. Restart the backend. The log says `Push notifications on: Firebase project <id>`; without the file it says
   `Push notifications off: …` and everything else works as before.

Property: `push.fcm.credentials-file` (env `FCM_CREDENTIALS_FILE`); `push.fcm.api-base-url` (env `FCM_API_BASE_URL`,
default `https://fcm.googleapis.com`, only for tests). The project id is read from the key file.

## App side (Saarthi, occplsoftech/courier-mobile-app)

`android/app/google-services.json` (and `ios/Runner/GoogleService-Info.plist` for iOS) from the same Firebase project,
registered in Firebase with the app's Android package `com.softech.branch_ops` (its `applicationId`). Without the file the app builds and
push is simply off. See the app's `docs/push-notifications.md`.
