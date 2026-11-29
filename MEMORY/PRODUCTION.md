# Production — courier (owner, 2026-11-29)

**Decision: the current server (EC2, 65.0.187.198, today `*.dev.occplsoftech.com`) becomes production.** No separate dev
server for now. Production names: `courier.occplsoftech.com` (staff), `portal.occplsoftech.com` (customer shipping portal),
platform on `admin` / `auth` / `api.occplsoftech.com`. The courier starts **clean** (OCCPL's setup is loaded, then old
data imported). Every merge is tested and built automatically, then **waits for the owner's approval** before it reaches
the server.

Steps marked *you* need the owner's access (AWS / Route 53 / GitHub / SSH as `occpl`). Do them in this order; the app is
down from step 3 to step 6 (plan about an hour, outside business hours). The server bundle and scripts are in the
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

## 5. Clean courier database (you, on the server)
```bash
cd /opt/occpl && set -a && . ./.env && set +a
docker compose stop courier-backend courier-frontend courier-portal
docker compose exec -T mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "DROP DATABASE courier_db; CREATE DATABASE courier_db CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; GRANT ALL ON courier_db.* TO 'courier'@'%'; FLUSH PRIVILEGES;"
docker compose up -d courier-backend && docker compose logs -f courier-backend   # Flyway builds everything (pincodes, zones, regions): several minutes
docker compose up -d courier-frontend courier-portal
```
Only the courier database is emptied; the platform (companies, Keycloak users) is kept.

## 6. First courier admin, plan, company (you)
1. `COURIER_BOOTSTRAP_SUPER_ADMIN_EMAIL` / `..._PASSWORD` in `.env`, `docker compose up -d courier-backend`, check the log,
   then **delete both lines** and up again (RUNBOOK §9 step 11.6). Sign in at `https://courier.occplsoftech.com`, create
   the subscription plan named in `COURIER_DEFAULT_PLAN_CODE`.
2. **Provision OCCPL again**: the courier forgot the company in step 5, and answers 403 to anyone signing in for it until
   the platform sends it again. In the portal: the OCCPL company → its courier product → re-provision (or remove and add
   the product). Then open Courier from the portal: you arrive as company admin.

## 7. OCCPL's setup and old data (you, in the app)
1. Load OCCPL's setup: masters, zone tariff, Pune cash rate card, Charges Master — the migrations only seeded companies that
   existed when they ran, so a new company has none (see AI_CONTEXT "company setup transfer").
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
