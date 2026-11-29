# Production — courier (owner, 2026-11-29)

**Decision: the current server (EC2, 65.0.187.198, today `*.dev.occplsoftech.com`) becomes production.** No separate dev
server for now. Production names: `courier.occplsoftech.com` (staff), `portal.occplsoftech.com` (customer shipping portal),
platform on `admin` / `auth` / `api.occplsoftech.com`. The courier keeps OCCPL's setup (zones, regions, company rate
cards, Charges Master, masters); **V197 deleted the test customers, shipments and branches** (backup tables
`backup_20261129_*`), then old data is imported. Every merge is tested and built automatically, then **waits for the owner's approval** before it reaches
the server.

Steps marked *you* need the owner's access (AWS / Route 53 / GitHub / SSH as `occpl`). Do them in this order; sign-in is
interrupted from step 3 to step 4 (plan about an hour, outside business hours). The server bundle and scripts are in the
**OCCPL repository** (`OCCPL-SAAS-ADMIN-PORTAL`, `infra/vps`, RUNBOOK.md).

## 1. Back up first (you, on the server)
```bash
cd /opt/occpl && bin/backup.sh                       # dumps every database (incl. courier_db) and uploads it if BACKUP_S3_URI is set
ls -lh /opt/occpl/backup/                            # keep a copy of the newest dump off the server as well
```

## 2. DNS (you, Route 53 zone `occplsoftech.com`)
Add A records, TTL 300, value `65.0.187.198`: `admin`, `api`, `auth`, `courier`, `portal`. Wait until they resolve
(`dig +short courier.occplsoftech.com`). Leave the `.dev.` records for now; remove them after step 9.

## 3. Production addresses and hardening (you, `/opt/occpl/.env`)
- `DOMAIN=occplsoftech.com` (was `dev.occplsoftech.com`), `COURIER_HOST=courier.occplsoftech.com`,
  `PORTAL_HOST=portal.occplsoftech.com`.
- Remove the dev-only relaxations: `MFA_PLATFORM_REQUIRED=false` (delete the line), any `ALLOW_PUBLIC_ADMIN_CONSOLE`;
  set `ADMIN_IPS` to only your office/home IP (`x.x.x.x/32`).
- Production keys only here (never in GitHub): Razorpay **live** keys, SMTP, courier partners' production credentials.
  Rotate every password used during development (Keycloak admin, MySQL, SMTP, test logins).
- `cd /opt/occpl && docker compose up -d` — Caddy gets the new certificates (needs step 2).

## 4. Keycloak and the platform on the new names (you, RUNBOOK §9 steps 10 and 13 with production hosts)
In realm `occpl`, replace the `.dev.` addresses in every client's *Valid redirect URIs* / *Web origins*: the admin portal,
`courier-web` (`https://courier.occplsoftech.com/sso`, origin `https://courier.occplsoftech.com`), the shipping portal
(`https://portal.occplsoftech.com/...`). In the portal (Super Admin): Products → courier → app URL
`https://courier.occplsoftech.com`, publish. Everyone signs in again (the token issuer changed).

## 5. Test data (done by V197 on deploy)
The test customers, shipments, branches, customer charges and branch / portal logins were deleted by migration V197
(owner, 2026-11-29); OCCPL's setup and the admins are kept. Nothing to do here; do **not** empty the courier database.

## 6. Sign-in on the new names (you)
Sign in at `https://courier.occplsoftech.com` (or open Courier from the portal) as a company admin. The company and the
courier admins are kept, so no re-provisioning is needed.

## 7. Old data (you, in the app)
1. Check that OCCPL's setup is there: Zone Tariff (zones, Pune cash rate card), Charges Master, service types.
2. Import in order: Administration → **Import Old Branches** → Business Customer → **Import Old Customers** → OCCPL
   Operation → **Import Old Shipments**.
3. Book one cash and one credit shipment end to end; print the AWB and the invoice.

## 8. GitHub release to this server (you, in **both** `courier-service` and `courier-web`)
1. Settings → Environments → new **production**: *Required reviewers* = you; deployment branch `main`.
   Variables `VPS_HOST=65.0.187.198`, `COURIER_URL=https://courier.occplsoftech.com`. Secrets `VPS_SSH_KEY`,
   `VPS_KNOWN_HOSTS`: a **new** key pair (`ssh-keygen -t ed25519 -N '' -C courier-deploy-prod -f courier-deploy-prod`), its
   public half on the server in `~occpl/.ssh/authorized_keys` as
   `command="/opt/occpl/bin/courier-deploy.sh",restrict ssh-ed25519 AAAA… courier-deploy-prod`; delete the private file
   after saving it in GitHub. Remove the old dev key line from `authorized_keys`.
2. Settings → Variables (repository): **`DEPLOY_PRODUCTION=true`**, **`DEPLOY_DEV=false`**. Delete the `dev` environment.
3. From then on: merge → tests and image build → *Deploy to production* waits → **Review deployments → Approve**.
   Approve `courier-service` before `courier-web` when a change has both. Roll back: Actions → Release → Run workflow →
   full SHA + target `production`.

## 9. The platform repository (you, or its maintainer)
Its *Release* also deploys to this server as "dev" with `HOST_SUFFIX=dev.`. Move it the same way: environment
`production` (`VPS_HOST=65.0.187.198`, empty `HOST_SUFFIX`, required reviewer), `DEPLOY_PRODUCTION=true`, and stop its dev
target — otherwise its smoke test calls the old `.dev.` addresses and fails.

## Later: a dev server again
Create a new EC2 with the `.dev.` names (RUNBOOK §9), a `dev` environment in each repository, and set `DEPLOY_DEV` back
to `true` (or delete it): merges then go to dev first, production after approval.
