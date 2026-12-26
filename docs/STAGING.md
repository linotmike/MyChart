# Private DigitalOcean staging

Synthetic data only. This is a two-person test environment, not approval for
real patients, live settlement, government integrations or production hosting.
Use the [operations runbook](RUNBOOK.md) for database roles, recovery and incidents.

## 1. Preserve the current site before cutover

- Inventory the droplet's current web server, containers/services, domains, ports,
  database, uploaded files and secrets. Do not stop unrelated services.
- Take a droplet snapshot and an application-consistent database/files backup;
  verify the existing site's recovery instructions. A snapshot alone is not a
  proven database backup.
- Keep the old deployment and its configuration for rollback. Build MyChart in
  a separate directory and use the dedicated Compose project `mychart-staging`.
- If ports 80/443 already belong to the current site, arrange an explicit cutover
  or use a separate staging droplet. Do not start a competing proxy on those ports.

The repository does not replace or delete the currently hosted site automatically.

## 2. Configure the private staging stack

Use a Linux droplet with Docker/Compose, adequate disk space and a staging DNS
name. The initial 2 vCPU/4 GB RAM sizing is a starting estimate, not load-test evidence.
Allow HTTPS and certificate validation (443/80); restrict SSH to approved operators.
Do not publish 8080, 5432, 1025 or the Mailpit UI to the internet.

After the changes are merged and CI is green, check out the reviewed commit:

```bash
git clone https://github.com/linotmike/MyChart.git ~/mychart-staging
cd ~/mychart-staging
git checkout <reviewed-commit>
cd deploy
cp .env.example .env
chmod 600 .env
```

Fill `.env` privately:

- Set `MYCHART_PROFILE=staging`, `MYCHART_DOMAIN=<staging-domain>` and
  `MYCHART_FRONTEND_URL=https://<staging-domain>`.
- Supply distinct strong superuser, migration-owner and runtime-app database
  credentials. Generate a separate 32-byte Base64 `MYCHART_TWO_STEP_KEY` with
  `openssl rand -base64 32`, and back it up securely, separately from the database.
- Set a first administrator's bootstrap email/password. Remove both bootstrap
  values immediately after the first successful sign-in and MFA enrollment.
- Set two **distinct** outer-gate usernames, `MYCHART_STAGING_OWNER_USER` and
  `MYCHART_STAGING_COFOUNDER_USER`. Choose separate random passwords (at least
  24 characters), different from MyChart passwords. Generate each bcrypt hash
  interactively, without putting its password in command arguments:

  ```bash
  docker run --rm -it caddy:2 caddy hash-password
  ```

- Save the corresponding hashes in `MYCHART_STAGING_OWNER_HASH` and
  `MYCHART_STAGING_COFOUNDER_HASH`, **inside single quotes** so Compose preserves
  their dollar signs. Share passwords through a secure channel, never Git or chat.

Always include the staging override:

```bash
docker compose -p mychart-staging -f docker-compose.yml -f docker-compose.staging.yml config --quiet
docker compose -p mychart-staging -f docker-compose.yml -f docker-compose.staging.yml up -d --build
docker compose -p mychart-staging -f docker-compose.yml -f docker-compose.staging.yml ps
```

The override installs the two-credential Caddy gate on **all application paths**,
including assets, API, FHIR metadata and health. There is no public health/login
exception. Missing usernames/hashes fail configuration. TLS certificate challenges
are handled by Caddy, not by an application-access exception.

It also forces staging, sandbox payments, logging-only SMS, disabled demo seeding
and disabled background jobs. Email is captured by an internal Mailpit instance;
it is not delivered to real inboxes. MFA remains required for privileged MyChart
accounts. The app and database have no published host ports.

For captured invitation/reset emails, use an SSH tunnel rather than opening Mailpit:

```bash
ssh -L 18025:127.0.0.1:18025 <ssh-user>@<droplet>
```

Then open `http://127.0.0.1:18025` locally.

## 3. Acceptance and cutover

1. Without browser-gate credentials, `/`, `/api/v1/auth/csrf`,
   `/actuator/health/readiness` and `/fhir/r4/metadata` must return HTTP 401.
2. Each of the two gate credentials must work; unconfigured/incorrect credentials
   must fail. Confirm a valid public HTTPS certificate without certificate bypasses.
3. Sign into MyChart separately, enroll privileged MFA and save recovery codes.
   Provider/patient accounts still follow the normal approval/invitation workflow.
4. Check readiness (curl prompts for the password):
   ```bash
   curl --fail --user <gate-user> https://<staging-domain>/actuator/health/readiness
   ```
5. Exercise synthetic registration, invitations, family switching, mobile pages,
   session expiry, logout and sandbox checkout. Confirm that no real messages or
   money move. Check logs and disk space.
6. Test a backup restore on a separate scratch environment. Keep encrypted
   off-server backups and the separate MFA key; measure recovery before relying
   on them. Never use `down --volumes` or restore over the running staging database
   as a routine upgrade.
7. Only after these checks, switch the intended domain/service away from the old
   site using the inventoried cutover procedure. Retain a tested rollback path.

Browser Basic authentication is an additional password boundary, not proof of
someone's identity. Browsers may cache these credentials after MyChart logout;
use a private browser session on shared devices and rotate/revoke the relevant
gate hash when access must end. MyChart logout ends the application session.

The outer gate deliberately prevents unauthenticated external callbacks and
competes with Bearer integration credentials in the Authorization header.
Do not bypass it for live payments or partner connectors during this private pilot.

## 4. Verification boundaries

- The recovery tests are opt-in through `MYCHART_RECOVERY_DB_URL`,
  `MYCHART_RECOVERY_DB_USER`, `MYCHART_RECOVERY_DB_PASSWORD`, and optionally
  `MYCHART_PG_BIN`. Use a dedicated loopback PostgreSQL scratch server with an
  administrative account and PostgreSQL client tools. The tests create/drop only
  UUID-named scratch databases/roles, never restore into the supplied database.
- Run `./mvnw -B -Dtest=DatabaseRecoveryPostgresTest test` on Linux
  (`.\mvnw.cmd` on Windows). They verify clean install, upgrade from the
  pre-reliability dashboard schema, exact table restoration, sequences,
  append-only history, restricted roles and separately recovered MFA key material.
- CI also runs the opt-in HTTPS staging browser test on a **fresh disposable**
  Compose stack. It creates synthetic accounts and enrolls MFA. Do not run this
  destructive-to-fixture workflow against existing personal/production accounts.
- Passing local drills is not proof of DigitalOcean networking, public certificate
  issuance, encrypted off-site recovery, approved RTO/RPO, comprehensive accessibility,
  load capacity or partner/clinical/legal acceptance.
