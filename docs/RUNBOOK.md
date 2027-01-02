# MyChart Ethiopia: production runbook

How to deploy, run, back up and recover MyChart Ethiopia. Written for whoever is on call. Commands assume
the single-server stack in `deploy/` (Docker Compose); adapt them for Kubernetes or a managed database.

## 1. What runs where

| Part | What it is | Notes |
|---|---|---|
| `app` | One Spring Boot container: the API and the web app | Profile `prod`. Port 8080, inside the Docker network only |
| `db` | PostgreSQL 16 | Data in the `db-data` volume. Schema managed by Liquibase on app start |
| `caddy` | Reverse proxy | Gets and renews the HTTPS certificate for `MYCHART_DOMAIN` automatically |
| `backup` | `pg_dump` every night at 01:00 Addis Ababa time | Files in `deploy/backups/` on the host |
| Chapa | Payment provider (outside) | Calls `https://<domain>/api/v1/payments/webhook` |
| AfroMessage | SMS provider (outside) | Called by the app's background job |
| SMTP server | Email (outside) | Invitations, password resets, alerts |

**One `app` instance by default; more when needed.** Sign-in sessions are kept in the database, so several
`app` servers can run against the same database behind a load balancer, with no sticky sessions: a person stays
signed in whichever server answers, and signing out, "sign out everywhere", a password reset or a disabled account
end their sessions on every server. CI proves this on every pull request by running the staging test across two
servers. When running more than one:

- Set `MYCHART_JOBS_ENABLED=false` on every server except one, so reminders and texts are sent once.
- Leave out `MYCHART_BOOTSTRAP_EMAIL` and `MYCHART_BOOTSTRAP_PASSWORD` (they are for the first start only); a server
  that still has them refuses to start once the first administrator exists.
- Point the load balancer's health check at `/actuator/health/readiness` on each server.
- Two limits are still counted per server, so with N servers they allow N times as many attempts: the per-address
  sign-in limit (30 failures per address, across accounts) and wrong activation-code guesses. The per-account
  lockout (5 wrong passwords) is in the database and holds across servers.

## 2. First deployment

1. **Server:** Linux with Docker and the Compose plugin, ports 80 and 443 open, and a DNS `A` record for the
   domain pointing at it. 2 vCPU and 4 GB RAM is enough to start.
2. **Code:** `git clone https://github.com/linotmike/MyChart.git && cd MyChart/deploy`
3. **Settings:** `cp .env.example .env`, then fill in every value (section 3). Use `openssl rand -base64 32` for
   the database password. `chmod 600 .env`.
4. **First administrator:** set `MYCHART_BOOTSTRAP_EMAIL` and a strong `MYCHART_BOOTSTRAP_PASSWORD` (at least
   12 characters).
5. **Start:** `docker compose up -d --build`. The first build takes several minutes.
6. **Check:** `docker compose logs app | tail -50` should show no `cannot start in production`.
   `curl -fsS https://<domain>/actuator/health/readiness` should print `{"status":"UP"}`.
7. **Sign in** at `https://<domain>` as the administrator, then **remove** both `MYCHART_BOOTSTRAP_*` values from
   `.env` and run `docker compose up -d` again.
8. **Payments:** in the Chapa dashboard, set the webhook URL to `https://<domain>/api/v1/payments/webhook` and the
   webhook secret to the same value as `CHAPA_WEBHOOK_SECRET`. Make one small real payment and check it shows as
   paid with a receipt.
9. **Texts:** turn on text alerts for a test patient and check the confirmation text arrives (within about a
   minute). Then check **Personal Information → Texts we sent you** shows it as Sent.
10. **Backups:** run the restore drill (section 5) once before real patients are added.

The app refuses to start in production with unsafe settings. The log names the setting, for example:
sandbox/test payments, logging-only SMS, missing privileged MFA roles, shared
migration/runtime database credentials, a non-https address, or missing email.

## Staging

For the two-person DigitalOcean test deployment, use the
[private staging guide](STAGING.md) and **both** Compose files. That override adds
an all-path browser password gate, internal Mailpit, sandbox payments and disabled
legacy demo/background jobs. It enables Test Lab starter data with generated
role credentials, safe retire/recreate resets, and optional two-founder bootstrap.
The [SSH helper commands](STAGING.md#quick-ssh-commands) initialize, deploy, check,
back up and stop only the private staging project. Do not expose the local
profile or use real patient data.

A staging server is set up exactly like production (this runbook), with `MYCHART_PROFILE=staging` in `deploy/.env`.
It has the same security settings as production, and also allows what production refuses, so complete journeys can be
tested end to end: the payment sandbox (`MYCHART_PAYMENTS_PROVIDER=sandbox`), Chapa test keys, and the synthetic demo
clinic (`MYCHART_DEMO_SEED=true`). Logging-only SMS and shared migration/runtime credentials warn in staging
rather than preventing startup; privileged MFA roles are still required. **Never put real patient data on staging.** Use its own database, keys and email
sender, never production's.

## Database accounts

MyChart uses three PostgreSQL accounts. The superuser (only for setup), the **owner** (owns the tables, runs
migrations and backups) and the **app** account (what the running app uses: read and write rows, nothing else).
Because the app account does not own the tables, it cannot remove the triggers that make the access log and payment
history append-only. A new server gets all three from `deploy/db-init/` on first start.

A server set up before this change has the app connecting as the superuser. To separate them, once, with the app
stopped: run `deploy/db-separate-roles.sql` as the superuser (instructions at the top of the file), set the
`MYCHART_DB_*` variables as in `.env.example`, and start the app.

## 3. Settings

All settings are environment variables in `deploy/.env`.

| Variable | Required | Meaning |
|---|---|---|
| `MYCHART_DOMAIN` | yes | Host name for the HTTPS certificate, such as `mychart.example.et` |
| `MYCHART_FRONTEND_URL` | yes | `https://` + domain. Used in email links |
| `MYCHART_DB_SUPERUSER`, `MYCHART_DB_SUPERUSER_PASSWORD` | yes | PostgreSQL superuser. Used only on first start to create the database and the two accounts below |
| `MYCHART_DB_OWNER_USER`, `MYCHART_DB_OWNER_PASSWORD` | yes | Owns the tables. Runs migrations at startup, and backups |
| `MYCHART_DB_APP_USER`, `MYCHART_DB_APP_PASSWORD` | yes | What the running app uses: read and write rows only. It cannot change tables or the append-only audit and payment logs |
| `MYCHART_SMTP_HOST`, `MYCHART_SMTP_PORT`, `MYCHART_SMTP_USERNAME`, `MYCHART_SMTP_PASSWORD`, `MYCHART_MAIL_FROM` | yes | Outgoing email. STARTTLS is required |
| `MYCHART_PAYMENTS_PROVIDER` | yes | Must be `chapa` in production |
| `CHAPA_SECRET_KEY`, `CHAPA_WEBHOOK_SECRET` | yes | From the Chapa dashboard. A `CHASECK_TEST-` key works for a staging server |
| `MYCHART_SMS_PROVIDER` | yes | `afromessage` in production; `log` is allowed only outside production |
| `AFROMESSAGE_TOKEN`, `AFROMESSAGE_IDENTIFIER_ID`, `AFROMESSAGE_SENDER` | with AfroMessage | From the AfroMessage account. Check the adapter against the account before launch |
| `MYCHART_TWO_STEP_KEY` | yes | 32 random bytes, Base64 (`openssl rand -base64 32`). Encrypts two-step sign-in secrets. Back it up separately from the database: losing it means everyone sets up two-step sign-in again |
| `MYCHART_TWO_STEP_REQUIRED_ROLES` | no (`PROVIDER,STAFF,PLATFORM_ADMIN`) | Must include all three privileged roles in production/staging. Patients can turn it on themselves |
| `MYCHART_JOBS_ENABLED` | no (true) | Background jobs. True on exactly one instance |
| `MYCHART_BOOTSTRAP_EMAIL`, `MYCHART_BOOTSTRAP_PASSWORD` | first start only | Creates the first administrator if none exists |
| `BACKUP_KEEP_DAYS` | no (14) | Nightly backups kept on the server |

**Secrets:** never commit `.env`. Rotating the database password means changing it in PostgreSQL
(`ALTER ROLE`) and in `.env`, then restarting `app`. Rotating Chapa or AfroMessage keys means changing them in
the provider's dashboard and in `.env`, then restarting `app`.

## 4. Upgrading and rolling back

```bash
cd MyChart && git fetch && git checkout <release-tag>
cd deploy && docker compose up -d --build app
docker compose logs -f app   # Liquibase applies new changesets on start
```

- **Before every upgrade, take a backup** (section 5, manual backup). Database changes are forward-only.
- **Rollback without schema changes** (the release notes say "no database changes"): check out the previous
  tag and run `docker compose up -d --build app`.
- **Rollback with schema changes:** stop `app`, restore the backup taken before the upgrade (section 5), then
  start the previous version. Anything written after the backup is lost, so prefer fixing forward.
- Expect a few seconds of downtime while `app` restarts. People stay signed in: sessions are in the database.
  (The first upgrade to sessions in the database signs everyone out once.)

## 5. Backups and restore

The `backup` service runs every night at 01:00 Addis Ababa time. It:

1. dumps the database (PostgreSQL custom format);
2. **every Sunday, restores that dump into a scratch database and checks it** (the measured restore drill): the
   schema version must match and the row counts of accounts, patients, appointments, bills and the access log must
   match the live database. The result and how many seconds the restore took are kept in `deploy/backups/status.env`;
3. **encrypts it** with [age](https://age-encryption.org) for `BACKUP_AGE_RECIPIENT`, giving
   `deploy/backups/mychart-YYYYMMDD-HHMMSS.dump.age`;
4. **copies it off the server** with rclone to `BACKUP_RCLONE_REMOTE`, if set;
5. keeps `BACKUP_KEEP_DAYS` days on the server.

The `monitor` service (section 6) alerts if a backup, the drill or the off-server copy fails.

**Set up encryption (once).** On a computer that is *not* the server, run `age-keygen -o mychart-backup.key`.
Put the line `Public key: age1…` into `.env` as `BACKUP_AGE_RECIPIENT=age1…`. Store `mychart-backup.key` in two
safe places away from the server (for example an encrypted USB key in a safe, and the founders' password
manager). Without the private key, backups can't be read; without the public key, they are written unencrypted
and the monitor warns every 6 hours.

**Set up the off-server copy (once).** Install rclone on your computer, run `rclone config` to add a remote (for
example an S3 bucket or Backblaze B2 with versioning on, in another region), and copy the resulting `rclone.conf` to
`deploy/rclone/rclone.conf` on the server (`chmod 600`). Set `BACKUP_RCLONE_REMOTE=<remote>:<bucket>/mychart`. The
copies are already encrypted, so the storage provider can't read them.

Back up, drill and copy now (for example before an upgrade):

```bash
docker compose exec backup /bin/bash /backup.sh --once
docker compose exec backup cat /backups/status.env
```

**Decrypt a backup** (on the computer that holds the private key):

```bash
age --decrypt --identity mychart-backup.key --output mychart.dump mychart-YYYYMMDD-HHMMSS.dump.age
```

Manual backup:

```bash
mkdir -p backups
docker compose exec -T db sh -c 'PGPASSWORD="$MYCHART_DB_OWNER_PASSWORD" pg_dump -h 127.0.0.1 -U "$MYCHART_DB_OWNER_USER" --format=custom mychart' > backups/manual-$(date -u +%Y%m%d-%H%M).dump
```

Restore (replaces all current data):

```bash
set -e
test -s backups/<file>.dump
docker compose exec -T db pg_restore --list < backups/<file>.dump > /dev/null
docker compose stop app
docker compose exec -T db sh -c 'PGPASSWORD="$POSTGRES_PASSWORD" dropdb -h 127.0.0.1 -U "$POSTGRES_USER" mychart'
docker compose exec -T db sh -c 'PGPASSWORD="$POSTGRES_PASSWORD" createdb -h 127.0.0.1 -U "$POSTGRES_USER" -O "$MYCHART_DB_OWNER_USER" mychart'
docker compose exec -T db sh -c 'PGPASSWORD="$POSTGRES_PASSWORD" psql -h 127.0.0.1 -U "$POSTGRES_USER" -d mychart -v ON_ERROR_STOP=1 -v owner="$MYCHART_DB_OWNER_USER" -v app="$MYCHART_DB_APP_USER"' <<'SQL'
ALTER SCHEMA public OWNER TO :"owner";
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE ALL ON DATABASE mychart FROM PUBLIC;
GRANT CONNECT ON DATABASE mychart TO :"app";
GRANT USAGE ON SCHEMA public TO :"app";
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO :"app";
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO :"app";
SQL
docker compose exec -T db sh -c 'PGPASSWORD="$MYCHART_DB_OWNER_PASSWORD" pg_restore -h 127.0.0.1 -U "$MYCHART_DB_OWNER_USER" -d mychart --no-owner --exit-on-error' < backups/<file>.dump
docker compose start app
```

**Restore drill.** The weekly automatic drill proves the dump restores and is complete. Once a quarter also do a
full drill: decrypt the latest off-server copy on another machine, restore it as above, start an `app` against it,
sign in and open a patient. Write down the date and how long it took.

Commands above assume the production Compose file. With private staging, include
`-p mychart-staging -f docker-compose.yml -f docker-compose.staging.yml` on every
Compose invocation. The environment references inside single quotes are expanded
in the database container, not an operator shell that may not have loaded `.env`.
The restore commands reapply the database/schema/default-privilege grants
from `db-init/10-roles.sh` **without recreating existing roles** before restoring.
The runtime account needs CONNECT/USAGE; table/sequence ACLs are restored from the dump.

## 6. Monitoring


The `monitor` service checks every 5 minutes, and emails `MYCHART_ALERT_EMAIL` through MyChart's own SMTP settings
when something is wrong: once when it starts, every 6 hours while it lasts, and once when it is fixed. It watches:

| Check | Alert when |
|---|---|
| MyChart answers (readiness, from inside the server) | 3 failures in a row (15 minutes) |
| Last night's backup | it failed, or the newest is more than 26 hours old |
| Weekly restore drill | it failed, or none for 8 days |
| Off-server copy | it failed |
| Encryption | backups are not encrypted |
| Disk | 90% full (`MONITOR_DISK_PERCENT`) |

`docker compose logs monitor` shows every check. Run one check now with
`docker compose exec monitor /bin/bash /monitor.sh --once`. The monitor runs on the same server, so also point an
outside uptime monitor at `https://<your domain>/actuator/health/readiness` to catch the whole server going down.

- **Health:** `GET /actuator/health/liveness` (the process is up) and `GET /actuator/health/readiness` (the
  database answers). Point an uptime monitor at readiness every minute and alert after 3 failures.
- **Logs:** `docker compose logs app`. Things worth alerting on:
  - `BACKUP FAILED` (from `backup`)
  - `was confirmed by the gateway with a different amount`: a payment needs checking
  - `succeeded for a bill that is already`: a double payment that must be refunded in Chapa
  - `Text message ... not sent`, repeated: check the AfroMessage balance and token
  - `Password reset email could not be sent` and `Notice email could not be sent`: check SMTP
- **Disk:** keep at least 20% free for the database volume and backups.
- **Imports:** platform administrators inspect **Facilities → Manage → Synchronization history**.
  FAILED/PARTIAL attempts need source-side investigation and safe resubmission; PROCESSING without a finish
  is incomplete, not proof of success. The view is bounded to 50 attempts/100 latest source versions.
  Alerting, payload retention and automatic retries are not implemented. See [the import contract](CONNECTING.md#10-workflow-authority-and-reliable-imports).

### Institutional configuration and upgrade

Back up before applying the additive workflow-authority/import-history migration. Existing workflow defaults,
global patient UUIDs and clinical grants are preserved. No historical source version is fabricated.
Test the nonempty upgrade and concurrent import/refill cases on PostgreSQL before a production rollout;
local H2 tests are not PostgreSQL evidence.

Institutional finance requires an active ADMIN/BILLING membership **and** existing patient access.
Check both before treating an empty clinic billing list as missing data. Facility-less bills remain
original-issuer managed. Moving a facility to another organization changes which organization membership
authorizes management of its bills; it does not rewrite the recorded issuer or transfer money.

Capability changes are platform-admin-only and audited. Review pending Tasks before disabling all external
workflows, which also disables key authentication. Disabling billing stops new invoices/checkouts, not
verification/settlement of existing payments. Do not turn imported records into editable native records
to work around an outage. There is no automatic override endpoint for ambiguous source-version conflicts.

Required ALLOWED audit events share the business database transaction. An audit persistence failure must
fail the operation, not be bypassed; inspect database availability/permissions. External gateway side effects
cannot be rolled back by that database transaction and still require provider-side reconciliation.

## 7. Common incidents

| Symptom | What to do |
|---|---|
| A patient is locked out ("Too many failed sign-in attempts") | It clears after 15 minutes, or immediately when they reset their password. No admin action needed |
| Many patients locked out at once | Likely password guessing. Check the access pattern in the logs; consider blocking the address at the firewall |
| A patient paid but the bill still shows as due | Ask them to open **Billing** again (it re-checks with Chapa). If it still shows due, look up the `tx_ref` in Chapa. The bill is marked paid only when Chapa confirms the same amount |
| Texts not arriving | Check **Texts we sent you** for the status, then the AfroMessage dashboard (balance, sender name approval) |
| Emails not arriving | Check SMTP credentials and the provider's sending limits. Invitations and resets can be sent again |
| The site is down | `docker compose ps`; `docker compose logs --tail=200 app db caddy`; check disk space; `docker compose up -d` |
| A suspected account compromise | Have the person reset their password (this ends the lockout and changes the password). Review their record's **access log** with them |
| An import is rejected with `conflict` | Compare the current resource/version with the source EMR; do not forge a newer timestamp. Resubmit only after the authoritative source is reconciled |
| A patient request/checkout is disabled | Check facility/organization status and the specific workflow authority; existing chart visibility and payment reconciliation are separate |

## 8. Security checklist

- HTTPS only (Caddy). The app sends HSTS, CSP, `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy:
  no-referrer` and a Permissions-Policy.
- Session cookies are `HttpOnly`, `Secure` and `SameSite=Strict`, and expire after 15 minutes idle.
- Sign-in lockout: 5 wrong passwords lock an account for 15 minutes.
- Payment webhooks are HMAC-checked and only trigger a verification with Chapa.
- Health endpoints show only `UP`/`DOWN`. No other actuator endpoints are exposed.
- Only ports 80 and 443 are open. The database is not reachable from outside the Docker network.
- Keep the server patched (`unattended-upgrades`), and rebuild the image monthly for base-image updates.

## 9. Data protection

MyChart processes health data, which is sensitive personal data under Ethiopia's Personal Data Protection
Proclamation No. 1321/2024 (in force since 24 July 2024, enforced by the Ethiopian Communications Authority).

**Hosting location matters.** Obtain qualified Ethiopian advice on applicable
local-storage and cross-border transfer requirements before using real patient
data. Include databases, backups, email and SMS processing locations. A synthetic-only
DigitalOcean staging deployment is not approval for production health-data hosting.

Before launch, with legal advice:

- register as a data controller where required, and appoint a responsible person
- publish a privacy notice that covers family access, text messages, payments (Chapa) and email
- agree data-processing terms with the hosting, email, SMS and payment providers
- set retention periods for records, access logs and backups
- have a breach-response plan: who decides, who notifies the authority and patients, and how quickly

Patients can already see who opened their record (**Access log**), every text sent to them, and who has family
access. Records are never deleted by the app: corrections mark entries as entered in error.
