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

## Quick SSH commands

These commands target **Ubuntu 22.04/24.04**, with Docker Engine and Compose v2
already installed. Check `cat /etc/os-release`, `sudo docker version` and
`sudo docker compose version` first. For another distribution, use its Docker
installation instructions rather than running Ubuntu package commands.

Install the small helper prerequisites (this does not replace Docker):

```bash
sudo apt-get update
sudo apt-get install -y git curl openssl jq util-linux
```

If Docker is absent on a fresh Ubuntu droplet, use the official repository:

```bash
sudo apt-get install -y ca-certificates
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
sudo chmod a+r /etc/apt/keyrings/docker.asc
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "$VERSION_CODENAME") stable" | sudo tee /etc/apt/sources.list.d/docker.list >/dev/null
sudo apt-get update
sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
```

**Do not run that installation block over an existing Docker/containerd
installation used by the old site.** Keep the current runtime, or arrange a
reviewed runtime upgrade separately. Do not uninstall conflicting packages just
to force these commands to work.

After taking the backups in section 1, clone into a new directory. Replace the
commit placeholder with the full validated release commit supplied with the
release; do not use an unreviewed moving branch head:

```bash
git clone --branch feature/private-staging-readiness https://github.com/linotmike/MyChart.git ~/mychart-staging
cd ~/mychart-staging
REVIEWED_COMMIT='<full-validated-40-character-commit>'
git checkout --detach "$REVIEWED_COMMIT"
sudo bash deploy/staging.sh init
```

`init` prompts for the domain, your two different administrator emails, and four
different passwords: each person's MyChart password and browser-gate password.
Private synthetic staging has no password-length minimum: use nonempty passwords
of up to 64 printable ASCII characters, without spaces, single quotes or
backslashes. Strong passwords remain recommended because the site is internet-facing.
This exception applies only to first-start founder passwords and the browser gate;
production/local bootstrap, signup and password-reset rules are unchanged.
Passwords are entered without terminal echo; gate passwords go to
Caddy through stdin, not command arguments. Save them in your password manager.
The helper generates separate database passwords and the encryption key, and
creates a private `.env` without overwriting an existing one. Outer usernames
are **owner** and **cofounder**; application usernames are your two emails.

Arrange the old site's controlled cutover so 80/443 are available, and point the
DNS name at the droplet. Then:

```bash
sudo bash deploy/staging.sh up "$REVIEWED_COMMIT"
sudo bash deploy/staging.sh status
```

`up` validates both Compose files, requires a clean tracked worktree at the exact
commit, builds before changing containers, and checks valid public HTTPS,
outsider denial and private readiness. Curl prompts for the **owner browser-gate
password**, not the MyChart password. A failure is not a successful deployment:
inspect `sudo bash deploy/staging.sh logs` and preserve the rollback deployment.
It never stops the old site, deletes volumes or modifies DNS/firewall rules.
The staging image has its own `mychart-staging:latest` tag.

Open the HTTPS site. Each founder signs in with their own gate credentials and
their own MyChart administrator account, enrolls MFA, and saves recovery codes.
After **both** accounts work, clear all four first-start credentials before any
restart:

```bash
sudo bash deploy/staging.sh clear-bootstrap
```

This changes only the bootstrap fields in `.env`, recreates only MyChart, and
checks private readiness again. It does not reset passwords, MFA, or sample data.
Back up `.env` encrypted and store its `MYCHART_TWO_STEP_KEY` separately from
database backups. Do not print `.env`, commit it, or send it through chat.

For subsequent reviewed upgrades:

```bash
cd ~/mychart-staging
sudo bash deploy/staging.sh backup
git fetch origin
REVIEWED_COMMIT='<next-full-validated-40-character-commit>'
git checkout --detach "$REVIEWED_COMMIT"
sudo bash deploy/staging.sh up "$REVIEWED_COMMIT"
```

The backup command creates a custom-format database archive and checks that
`pg_restore` can read its contents; it is **not** a restore drill. Copy the archive
off-server encrypted and follow the runbook for an actual scratch restore.
`sudo bash deploy/staging.sh stop` stops only this project and keeps its volumes.
Upgrades migrate the existing database and keep the current Test Lab generation.
Do not change database passwords or the encryption key as an ordinary upgrade.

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

This is the manual alternative to `staging.sh init`; do not do both.
Fill `.env` privately:

- Set `MYCHART_PROFILE=staging`, `MYCHART_DOMAIN=<staging-domain>` and
  `MYCHART_FRONTEND_URL=https://<staging-domain>`.
- Supply distinct strong superuser, migration-owner and runtime-app database
  credentials. Generate a separate 32-byte Base64 `MYCHART_TWO_STEP_KEY` with
  `openssl rand -base64 32`, and back it up securely, separately from the database.
- Set a first administrator's bootstrap email/password. Remove both bootstrap
  values immediately after the first successful sign-in and MFA enrollment.
  For two separate administrators, also set `MYCHART_BOOTSTRAP_COFOUNDER_EMAIL`
  and `MYCHART_BOOTSTRAP_COFOUNDER_PASSWORD` on the **same empty-database first
  start**, with a different email/password. Clear all four values after both
  founders enroll MFA. Existing deployments cannot use bootstrap to add accounts.
- Set two **distinct** outer-gate usernames, `MYCHART_STAGING_OWNER_USER` and
  `MYCHART_STAGING_COFOUNDER_USER`. Choose separate nonempty passwords,
  different from MyChart passwords; long random passwords are recommended.
  Generate each bcrypt hash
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

It also forces staging, sandbox payments, logging-only SMS, disabled legacy demo
seeding, enabled Test Lab starter data and disabled background jobs.
Email is captured by an internal Mailpit instance;
it is not delivered to real inboxes. MFA remains required for privileged MyChart
accounts. The app and database have no published host ports.

For captured invitation/reset emails, use an SSH tunnel rather than opening Mailpit:

```bash
ssh -L 18025:127.0.0.1:18025 <ssh-user>@<droplet>
```

Then open `http://127.0.0.1:18025` locally.

## Test Lab: starter data, test roles and safe resets

The private override enables `MYCHART_TEST_LAB_ENABLED` and
`MYCHART_TEST_LAB_SEED_ON_START`. On first start, after administrator bootstrap,
one synthetic native facility/organization is created with a doctor, assigned
clinic staff member, patient, and separate front-desk account. The sample patient
has two conditions, one allergy, two medications, three results (two released),
a past encounter, an upcoming appointment, messages, a refill request and two
unpaid institutional bills. They are registered at the sample clinic, so the
front desk can book and bill without seeing clinical records.

Sign into either founder's administrator account and choose **Test Lab**:

- **Reveal test password** explicitly retrieves the current generated password
  and role emails. Credentials are encrypted with the existing MFA key, responses
  are `no-store`, and each reveal is audited. No fixed public staging passwords,
  browser storage or password-containing links are used.
  This is the fixture's initial password: if you change an account's password,
  use your changed password or retire/recreate the fixture.
- Use a separate private browser window, or log out and sign in as the selected
  synthetic role. Keep using your own outer-gate login. Doctor and staff accounts
  must enroll MFA normally; there is no impersonation/MFA bypass.
- Use the clinic/front-desk pages to add data. Cancel appointments, void bills,
  and use entered-in-error corrections rather than deleting history.
- Type **RETIRE AND RECREATE** to disable/sign out only the four tracked current
  synthetic accounts, suspend their facility and organization, and create fresh
  starter data and logins. Clinical, financial and audit history remains.
  Founder accounts and unrelated clinics are untouched. Data you add to the
  sample clinic stays with its retired history; separately invited accounts are
  not auto-disabled and lose institutional access when the organization suspends.
- A stale browser tab cannot reset or reveal a newer generation; refresh first.
  Required audit failure rolls back the whole operation and does not end sessions.

Startup is idempotent and preserves the current generation on upgrades/restarts.
The initial automatic seed uses an enabled administrator context, with a distinct
`TEST_LAB_INITIALIZE` audit event identifying automatic provisioning. It never
creates or modifies founder accounts itself. Test Lab endpoints/navigation are
absent when disabled or outside staging; production refuses enabled Test Lab
configuration, including mixed staging/production profiles.

## 3. Acceptance and cutover

1. Without browser-gate credentials, `/`, `/api/v1/auth/csrf`,
   `/actuator/health/readiness` and `/fhir/r4/metadata` must return HTTP 401.
2. Each of the two gate credentials must work; unconfigured/incorrect credentials
   must fail. Confirm a valid public HTTPS certificate without certificate bypasses.
3. Sign into MyChart separately, enroll privileged MFA and save recovery codes.
   Test Lab accounts are synthetic fixtures; all other provider/patient accounts
   still follow the normal approval/invitation workflow.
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
