# Production — courier (owner, 2026-11-29)

Decisions: production runs on **its own server** (EC2, the same kind as dev); dev stays as it is for now. Releases go
**dev first, then production after approval** (same image). Production starts with a **clean database**; OCCPL's setup is
loaded after the company exists, then old data comes in with the import screens. Hosts: `courier.occplsoftech.com`
(staff) and `portal.occplsoftech.com` (customer shipping portal); the platform on `admin` / `auth` / `api.occplsoftech.com`.

The server itself (platform + courier on one machine) follows the **OCCPL repository** (`OCCPL-SAAS-ADMIN-PORTAL`),
`infra/vps/RUNBOOK.md`: §1–§6 for the platform, §9 steps 11–14 for the courier — with the production values below
instead of the `.dev.` ones. Commands marked *you* need the owner's AWS / Route 53 / GitHub / server access.

## 1. Server (you)
- EC2 in `ap-south-1`, Ubuntu 24.04, `t3.large`, 80 GiB gp3, Elastic IP, IMDSv2 only, security group 22 / 80 / 443
  (RUNBOOK §9 step 6 describes doing it in the console; `infra/aws/dev` Terraform is for the `.dev.` hosts only).
- Copy the bundle and run `install.sh`, then `bin/init-env.sh` with domain `occplsoftech.com` (RUNBOOK §4, §9 step 2–3).
  **Keep `.env` in a password manager.** Production keeps MFA for platform roles on; the Keycloak console only from your IP.
- Backups: `BACKUP_S3_URI` to a production bucket (not the dev one); check `bin/backup.sh` ran the next morning.

## 2. DNS (you, Route 53 zone `occplsoftech.com`)
A records to the Elastic IP, TTL 300: `admin`, `api`, `auth`, `courier`, `portal`. They must resolve before the first
start (certificates).

## 3. Platform first start (you, RUNBOOK §5)
Release of the OCCPL repository to the `production` environment (its variable `DEPLOY_PRODUCTION=true`, reviewers),
first Super Admin, then register the courier product (RUNBOOK §9 step 10 with production hosts).

## 4. Courier on the server (you, RUNBOOK §9 steps 11–13 with production values)
1. `cd /opt/occpl && bin/courier-setup.sh courier.occplsoftech.com <PLAN_CODE> portal.occplsoftech.com`
   (generates the courier DB password, JWT secret and encryption key; `.env` only).
2. First courier Super Admin with `COURIER_BOOTSTRAP_SUPER_ADMIN_EMAIL/PASSWORD` (remove both lines afterwards), then create
   the plan `<PLAN_CODE>`.
3. File uploads: a **production** S3 bucket (`occpl-prod-files`, private), `COURIER_FILES_S3_*` in `.env`.
4. Sign in with OCCPL: Keycloak clients `courier-web` (public, PKCE, redirect `https://courier.occplsoftech.com/sso`) and
   `courier-service` (confidential, service account); `OCCPL_PLATFORM_*` in `.env`.
5. Real-world settings in `.env`, never in GitHub: SMTP, Razorpay **live** keys, courier partners' production credentials.

## 5. Releases to production (you, in GitHub; the workflows are in both courier repositories)
In **each** of `courier-service` and `courier-web`:
1. Settings → Environments → **production**: *Required reviewers* = you (and a second person if possible); deployment
   branch `main`.
   - variables `VPS_HOST` = the Elastic IP, `COURIER_URL` = `https://courier.occplsoftech.com`
   - secrets `VPS_SSH_KEY` / `VPS_KNOWN_HOSTS`: a **new** key pair only for production, its public half on the production
     server in `~occpl/.ssh/authorized_keys` as
     `command="/opt/occpl/bin/courier-deploy.sh",restrict ssh-ed25519 AAAA… courier-deploy-prod` (RUNBOOK §9 step 14).
2. Settings → Variables → repository variable **`DEPLOY_PRODUCTION` = `true`** — only once the server answers.

From then on: a merge deploys to dev and smoke-tests it; *Deploy to production* waits for **Review deployments → Approve**.
Approve **courier-service before courier-web** when a change has both. Roll back: Actions → Release → Run workflow → full
SHA + target `production`.

## 6. Company and data (you, in the apps)
1. Create the OCCPL company on the platform with the courier product; open Courier from the portal (creates the courier
   company and your company-admin user).
2. Load OCCPL's setup (masters, zone tariff, Pune cash rate card, Charges Master) — see BACKLOG "company setup transfer".
3. Import, in this order: Administration → **Import Old Branches**, Business Customer → **Import Old Customers**, OCCPL
   Operation → **Import Old Shipments**.
4. Check a cash and a credit booking end to end before going live.

## Before go-live
- Rotate every password and key shared during development; no dev logins or test data on production.
- Watch `docker stats` the first days (one `t3.large` runs Core, Keycloak, MySQL, Redis, portal and courier).
