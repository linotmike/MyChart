# MyChart Ethiopia

**Version 1.0.0.** See the [release notes](docs/RELEASE_NOTES.md) and the [production runbook](docs/RUNBOOK.md).

Commercial-launch planning: [current-state assessment and prioritized backlog](docs/LAUNCH_READINESS.md)
and [architecture, ERD, data dictionary and authorization matrix](docs/ARCHITECTURE.md).
These distinguish implemented/tested features from partner validation and production approval.

MyChart Ethiopia is a patient portal and clinic workspace for Ethiopia. Patients see their records, results, medications and bills, book visits, message their doctors, pay by telebirr, CBE Birr or card, and give family members access, in English or Amharic. Doctors and clinic staff run their day from an In Basket, chart, schedule and billing. Every access to a record is logged and visible to the patient. It is designed for low-bandwidth connections and shared devices.

The code contains a care workspace, administrator application review, provider-account linking, emailed patient/staff invitations, explicit care-team grants, and record-level clinical authorization. It supports local development and synthetic-only staging; it is not approved for production use with real patient data. See the [private DigitalOcean staging guide](docs/STAGING.md).

The authentication foundation supports a privately provisioned platform administrator and CSRF-protected session login/sign-out. Provider applications create disabled accounts; administrator approval creates a linked provider record and enables login. Clinical endpoints now require both an allowed role and database-backed patient/provider permissions. Platform administrators cannot access clinical records.

## Requirements

- JDK 21 (LTS)
- PostgreSQL 16 with a `mychart_db` database
- Maven Wrapper (`mvnw.cmd` on Windows)

## Backend structure

Java packages under `src/main/java/com/MyChart` are organized by layer:

```text
com.MyChart
|-- MyChartApplication.java
|-- config/          Spring and OpenAPI configuration
|-- controllers/     REST endpoints
|-- dto/             Validated requests and API responses, including pagination
|-- exceptions/      Application exceptions and centralized API error handling
|-- models/          JPA entities and domain status enums
|-- repositories/    Spring Data JPA persistence interfaces
|-- services/        Business logic and transaction boundaries
`-- utils/           Shared utilities, including password hashing
```

Controllers delegate to services, and services use repositories for persistence.
Unit tests mirror these packages under `src/test/java/com/MyChart`; application
integration tests remain in the root package. Database migrations and application
profiles remain under `src/main/resources`. This organization does not change API
routes, response formats, database tables, or the local-only controller profile.

## Local setup

Create a local PostgreSQL database and a dedicated development user with privileges to create and modify tables in that database. Set the username and password in your own PowerShell session before starting the application. Spring Boot's standard datasource environment variables override values in profile files. Do not paste credentials into chat or commit them to the project:

```powershell
$env:SPRING_DATASOURCE_USERNAME = "your-local-database-user"
$securePassword = Read-Host "Database password" -AsSecureString
$passwordPtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($securePassword)
try {
    $env:SPRING_DATASOURCE_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($passwordPtr)
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($passwordPtr)
}
.\mvnw.cmd spring-boot:run
```

The default connection is `localhost:5432/mychart_db`. Set `MYCHART_DB_URL` to a PostgreSQL JDBC URL if your local server uses a different address or port. For development and production profiles, `MYCHART_DB_URL` must be supplied. The checked-in configuration uses `MYCHART_DB_USER` and `MYCHART_DB_PASSWORD` placeholders; the standard Spring environment variables above override datasource settings in all profiles. Hibernate writes timestamps in UTC. Remove the password from your shell when finished with `Remove-Item Env:SPRING_DATASOURCE_PASSWORD`.

### Private email configuration

SMTP settings use backend environment variables only: `MYCHART_SMTP_HOST`,
`MYCHART_SMTP_PORT` (default 587), `MYCHART_SMTP_USERNAME`,
`MYCHART_SMTP_PASSWORD`, and `MYCHART_MAIL_FROM`. Set these privately in the
backend process environment; never put real usernames or passwords in tracked
configuration, frontend/Vite variables, scripts, or chat. Use the secure password
prompt pattern above for `MYCHART_SMTP_PASSWORD` and clear it when finished.
No credentials are copied from the separate CMS project.

Set `MYCHART_FRONTEND_URL` to the invitation-acceptance origin (default
`http://127.0.0.1:5173`). HTTPS is required except for localhost/127.0.0.1 HTTP.
SMTP requires authentication and STARTTLS, with five-second connection/read/write
timeouts. Missing configuration or SMTP failure returns HTTP 503; failed-send
invitations are revoked. SMTP acceptance is not proof of inbox delivery. There
is no durable outbox, automatic retry, or bounce processing yet.

Local `.env` files and `application-secrets.*` configuration files are ignored by
Git. Spring Boot does not automatically load `.env` files; use process environment
variables or explicitly configure an external, ignored secrets file. The local
improvement plan and progress report are also ignored and must remain untracked.
Ignoring a file does not remove previously committed copies from Git history.

### Database

PostgreSQL is the only supported database. Earlier MySQL support was removed:
there is one Liquibase changelog (`db/changelog/db.changelog-master.yaml`).
Existing local MySQL data is not migrated; recreate synthetic data in PostgreSQL.

The default `local` profile binds the server to `127.0.0.1:8080` and runs the selected Liquibase migrations on startup. Hibernate validates the schema; it does not create or update tables. Supported API controllers also run under guarded `staging` and `prod` profiles. Clinical endpoints are permission-scoped; API documentation is local-only. Other profiles deny HTTP requests. Use synthetic data on a trusted local machine only; do not expose the local profile to a network or use it for real patient information.

### Demo clinic (local only)

Start the backend with `MYCHART_DEMO_SEED=true` (local profile) to fill the database with a synthetic demo clinic:
a doctor with office hours, a staff member, and a patient with conditions, an allergy, medications, lab results
(two released, one waiting for review), a past visit, an upcoming appointment, two bills, a refill request and a
message thread. All four accounts use the password `mychart-demo-password`:

| Email | Role |
| --- | --- |
| `patient@demo.et` | Patient (Abebe Bekele) |
| `provider@demo.et` | Doctor (Dr. Hana Tesfaye) |
| `staff@demo.et` | Clinic staff assigned to the patient |
| `admin@demo.et` | Platform administrator |

It runs once: if `provider@demo.et` already exists it does nothing, so it is safe to leave the setting on. It never
runs under the `prod` profile.

## Local account and session foundation

For private two-founder droplet testing, use the [SSH deployment commands](docs/STAGING.md).
The staging **Test Lab** automatically creates a synthetic clinic and offers
audited role-logins and safe retire/recreate resets. It preserves clinical,
financial and audit history; normal permissions and MFA still apply. Both
founders can bootstrap separate administrator accounts on the same first start.
Do not use the published local demo passwords for private staging.

The agreed onboarding model is:

- Platform administrators review provider applications; providers cannot approve themselves.
- Approved providers invite patients and explicitly grant staff access.
- Staff see only assigned patients; patients see only their own records.
- Platform administrators manage accounts/approvals without routine clinical-record access.

These permissions are implemented with database-backed service authorization.
The first account can be provisioned only when the `accounts` table is empty.
In your own PowerShell session, set `MYCHART_BOOTSTRAP_EMAIL` to a synthetic
administrator email and read `MYCHART_BOOTSTRAP_PASSWORD` privately using the
`Read-Host -AsSecureString` pattern above. The password must contain at least
12 characters and at most 72 UTF-8 bytes. Start the backend once, then remove
both bootstrap variables from your shell immediately. A restart with bootstrap
variables still set fails rather than resetting an existing password. There is
no unrestricted registration endpoint, default account, or checked-in password.
Provision the administrator **before** accepting applications; the application
endpoint returns HTTP 409 until an enabled platform administrator exists, so an
applicant cannot occupy the first account and block administrator bootstrap.

The local session API uses Spring Security form login, **not JSON credentials**:

1. `GET /api/v1/auth/csrf` returns `{headerName, token}` and creates a session.
2. Keep the session cookie and `POST /api/v1/auth/login` with
   `application/x-www-form-urlencoded` fields `email` and `password`, and the
   returned CSRF token in the returned header name. Success is HTTP 204;
   invalid credentials return a generic HTTP 401.
3. `GET /api/v1/auth/me` returns the signed-in email and role authorities.
4. Fetch a **new** CSRF token after login, then `POST /api/v1/auth/logout` with
   that token and the session cookie. Success is HTTP 204; the session is invalidated.

Use the same origin throughout. Sessions are server-side, kept in the database
(Spring Session JDBC) so several servers share them and they survive a restart;
they rotate IDs on login and expire after 15 minutes of inactivity.
Cookies are HttpOnly, SameSite=Strict, and cookie-only (no URL session IDs).
Secure cookies are the default; only loopback local HTTP disables Secure.
CSRF protection remains enabled. Authentication responses are not cacheable.
Password recovery, brute-force/rate-limit protections, and distributed sessions
remain future work.
This is a local foundation, not production authentication certification.

Before any real-world pilot in Ethiopia, confirm applicable health-data, privacy, hosting, and operational requirements with qualified local stakeholders. This prototype does not claim regulatory compliance.

## Local provider onboarding

The React/TypeScript frontend is in `frontend/` and needs Node.js 20+ (22 recommended) and npm. Start the backend with the local profile, then in a second terminal run:

```powershell
cd frontend
npm install
npm run dev
```

Open the localhost URL printed by Vite. Its local-only development proxy forwards `/api` requests to `127.0.0.1:8080`; do not expose this proxy or backend to a network. Use one consistent hostname/origin throughout for session cookies, and use that URL for `MYCHART_FRONTEND_URL`. Administrators review provider applications; providers, staff, and patients use the scoped care workspace. The previous unscoped dashboard remains in source but is not mounted. Run `npm run build` in `frontend/` to type-check and build the UI.

### Provider application workflow

- Apply with a synthetic email, password, and display name. Email is normalized
  to lowercase and must be unique across accounts/applications. Passwords use
  the same 12-character minimum and 72-UTF-8-byte maximum as bootstrap.
- The backend always creates a disabled `PROVIDER` account, regardless of
  client-supplied role/enabled fields. Pending and denied applicants cannot log
  in; login returns the same generic invalid-credentials response.
- Only an enabled platform administrator can approve or deny. Approval
  transactionally creates a new provider record, uniquely links its account,
  enables login, and records the reviewer/time. Denial requires a reason and
  leaves the account disabled. Review operations lock the application row;
  decisions are final, and repeated/conflicting reviews return HTTP 409.
- Existing synthetic providers are not automatically linked or matched by name.
  New approval creates a new provider; unlinked legacy records remain unchanged.
- This is not medical credential verification or verified email ownership.
  There are no license checks, application-decision notifications, appeals,
  or resubmission flows yet. Do not use real applications or clinical data.

All mutations require a session cookie and a fresh CSRF token, including
anonymous application submission. JSON application/review endpoints:

| Endpoint | Access | Result |
| --- | --- | --- |
| `POST /api/v1/onboarding/provider-applications` | Local anonymous | HTTP 201 with pending application metadata |
| `GET /api/v1/onboarding/provider-applications?status=PENDING&page=0&size=20` | Platform administrator | Paginated review list; status can be PENDING, APPROVED, or DENIED; size 1-100 |
| `POST /api/v1/onboarding/provider-applications/{id}/approve` | Platform administrator | Approved application metadata |
| `POST /api/v1/onboarding/provider-applications/{id}/deny` | Platform administrator | Denied metadata; body `{"reason":"Synthetic review incomplete"}` |
| `GET /api/v1/onboarding/provider` | Approved provider | Only the signed-in account's provider ID and display name |

The application body is `{"email":"provider@example.test","password":"synthetic application password","displayName":"Synthetic Provider"}`.
No password or password hash is returned. The review list includes applicant
email and audit metadata, but never patient information. Swagger and non-local
HTTP access remain denied.

## Local care workspace

- New patients belong to the creating approved provider. Only that owner can
  email a patient invitation or add/remove additional approved providers.
  Additional providers can read shared patient records and create encounters,
  but cannot change ownership or control sharing.
- Staff accept an emailed invitation to join a provider. Membership permits
  managing that provider's availability/time off, but not patient access.
  Providers explicitly assign their staff to patients they can access.
  Staff can read assigned records and book/cancel/reschedule only for their
  assigned provider/patient combination; encounter creation remains provider-only.
- Patients accept an invitation to their specific record and see only their own
  record, encounters, and appointments. They can book/manage appointments with
  currently linked providers, but cannot edit encounters or provider schedules.
- Revocation is checked against the database on subsequent requests. Removing an
  additional provider also removes that provider's patient-specific staff grants.
  Revoking staff membership removes all its assignments for that provider.
- Legacy patients/providers are not matched by name or automatically granted
  ownership/accounts. Nullable new patient links preserve existing data; unowned,
  unlinked legacy records remain inaccessible.
- Invitation links expire after 48 hours and are single-use. Only a SHA-256 hash
  of the random token is stored; issuer responses contain ID, expiry, and SMTP
  status, never the token. Emails contain no patient-record details.
  Acceptance requires the invited email and either a new password or the existing
  account's current password. Existing roles/passwords are never reset or merged.
  Account linking, membership creation, and token consumption are transactional.
- The frontend removes invitation fragments from the URL, keeps tokens only in
  memory, and uses a no-referrer policy. Reloading an unaccepted link after its
  fragment was cleared requires reopening the email. It stores no credentials
  or invitation tokens in localStorage.

Care-team and invitation endpoints (all local, with service-level checks):

| Endpoint | Purpose |
| --- | --- |
| `POST /api/v1/invitations/patients/{patientId}` | Owner emails patient invitation; body `{"email":"patient@example.test"}` |
| `POST /api/v1/invitations/staff` | Provider emails staff invitation |
| `POST /api/v1/invitations/accept` | Anonymous or matching-account acceptance; body contains token, email, password; HTTP 204 |
| `GET /api/v1/access/context` | Current account's scheduling-provider context |
| `GET /api/v1/access/patients/{patientId}/providers` | Read permitted care-provider relationships |
| `GET /api/v1/access/patients/{patientId}/booking-providers` | Providers this caller may book/manage for this patient |
| `PUT` / `DELETE /api/v1/access/patients/{patientId}/providers/{providerId}` | Owner grants/revokes additional provider |
| `GET /api/v1/access/staff?patientId={patientId}` | Provider's staff with assignment flags; patient parameter optional |
| `PUT` / `DELETE /api/v1/access/patients/{patientId}/staff/{staffId}` | Provider assigns/unassigns its staff |
| `DELETE /api/v1/access/staff/{staffId}` | Provider revokes its staff membership and assignments |

The workspace includes patient creation, care-team management, encounter reads
and provider-only creation, weekly availability/time-off management, available
slots, and booking/cancellation/rescheduling. Patient and encounter lists are
paginated. Weekly scheduling and slot dates use Africa/Addis_Ababa; timestamps
and time-off/encounter inputs are explicitly labelled with the device timezone.
Care-team messaging is a separate future milestone.

### Staff-assisted doctor review dashboard

The clinic **Today** page shows the selected doctor's appointments for the Addis
Ababa calendar day, upcoming appointments through 30 days, and each appointment's
latest cancellation/reschedule in the last seven days. Earlier change history is
not stored in this dashboard. Staff with multiple memberships can choose **Clinic
doctor**; appointments and review queues remain scoped to that doctor and the
staff member's patient assignments.

**Flag for review** in a patient's chart creates a manual Normal/High priority
item, optionally linked to an appointment for that patient and doctor. The shared
queue appears on Today and in **In Basket** (the **Flagged items** tab for doctors).
Doctors and appropriately assigned staff can mark items reviewed; repeated review
returns HTTP 409. Manual priorities do not make clinical decisions or grant access.
Revoked patient/provider or staff assignments remove items from the caller's queue.
Dashboard reads and review creation/completion are audited. These endpoints are
available under `local`, `staging`, and `prod`, never to patients or platform administrators.
Connected appointment source labels remain visible; imported appointments retain
their existing read-only behavior. Identity-review links and undo operations move
manual review items with the patient's other records:

| Endpoint | Purpose |
| --- | --- |
| `GET /api/v1/dashboard/providers/{providerId}` | Scoped appointment overview |
| `GET /api/v1/dashboard/providers/{providerId}/review-items?reviewed=false&highOnly=false&page=0&size=10` | Priority-ordered review queue |
| `POST /api/v1/dashboard/providers/{providerId}/patients/{patientId}/review-items` | Create item: `priority`, `summary` (1-240 characters), optional `details` (up to 1000) and `appointmentId` |
| `POST /api/v1/dashboard/review-items/{itemId}/review` | Mark reviewed with the caller and timestamp |

Clinic patient navigation uses server-side pagination and search, not a cached
first page. `GET /api/v1/patients?page=0&size=10&q=...&providerId=...` searches
visible names, Fayda IDs and phone numbers (including local `09`/`07` notation).
`q` is at most 120 characters; `providerId` is optional and requires permission to
manage that doctor. Staff results for a selected doctor require a patient-specific
assignment to that doctor. Charts and newly registered patients are fetched by
ID independently of the list page. Message recipient selection is also paginated
and searchable.

## Related project reviewed

The separate `a_java_apps/cms` codebase is a home-services booking marketplace, not a medical system. Its appointment scheduling and availability patterns may be useful references, but its customer/business model, database setup, authentication approach, and domain entities should not be copied directly into MyChart. Adapt the appointment lifecycle to clinic/provider workflows and review security, privacy, and local operational requirements before adding real patient data.

## Clinical record: allergies, health issues and medications

- `GET /api/v1/patients/{id}/allergies`, `/conditions`, `/medications` for anyone who
  may read the patient (the patient, their providers, assigned staff).
- `POST` to the same paths records an entry; `PUT .../{entryId}/status` changes it.
  Only providers with access to the patient may write. Allergies are unique per
  substance (case-insensitive) while active. Conditions take an optional ICD-10 code
  (stored upper-case) and onset date. Medications take dose, instructions, start date
  and 0-12 refills.
- Nothing is deleted. A mistake is marked `ENTERED_IN_ERROR`: it disappears from the
  lists, stays in the database, and cannot be changed again. Conditions can be
  `RESOLVED` (still listed) and medications `STOPPED` (no longer listed).
- Patients request refills with `POST .../medications/{id}/refill-requests` (one pending
  request per medication); `GET .../refill-requests` lists them for the care team.
  Providers answer native requests through `PUT .../refill-requests/{refillId}/decision`.
  Request creation, decisions and medication status changes serialize on the medication:
  competing requests/answers return `409` rather than creating duplicate pending requests
  or consuming a refill twice.
- Every read and change is in the access log.

## Patient identity

Patients can carry two optional identifiers so the same person is recognized at every
facility:

- `nationalId`: the 12-digit Fayda number. Spaces and hyphens are ignored. It is unique
  across all patients: registering a second patient with the same number returns
  `409` with `"code": "patient-exists"` and never reveals the existing record.
- `phoneNumber`: Ethiopian mobile numbers are accepted as `09…`/`07…`, `9…`/`7…`,
  `2519…` or `+2519…` and stored as `+2519XXXXXXXX` / `+2517XXXXXXXX`; other countries
  must be in `+E.164` form. Landlines are rejected because the number is used for SMS.
  Phones are not unique (families share them), but a new patient with the same phone
  and date of birth as an existing one returns `409` with
  `"code": "possible-duplicate"` until the request is resent with
  `"acknowledgePossibleDuplicate": true`.
- `PUT /api/v1/patients/{id}/identifiers` replaces both identifiers (null or blank
  clears one). Only the owning provider or the patient themselves may call it, and it
  is recorded in the access log.
- Looking up an existing patient by Fayda number and requesting access to their record
  arrives with patient-controlled consent.

## Facilities

Hospitals, clinics, health centers, laboratories, pharmacies and imaging centers are
`facilities`, each with a type, ownership (public, private or NGO), region, city,
optional sub-city, address, phone and license number (unique, case-insensitive), and a
status (active or suspended). A provider can work at several facilities.

- Platform administrators manage facilities and affiliations:
  `POST /api/v1/admin/facilities`, `PUT /api/v1/admin/facilities/{id}`,
  `POST /api/v1/admin/facilities/{id}/suspend` and `/activate`,
  `GET /api/v1/admin/facilities?status=`, and
  `PUT` / `DELETE /api/v1/admin/facilities/{id}/providers/{providerId}`.
- Any signed-in user can search active facilities with
  `GET /api/v1/facilities?q=&type=&city=&page=&size=` (partial, case-insensitive name
  match; exact city), and see a facility with its providers at
  `GET /api/v1/facilities/{id}`. Suspended facilities are hidden from everyone except
  administrators and cannot take new providers.
- Facility administrators, appointments and patients tied to a facility, and a
  frontend for facility search are not implemented yet.

## Account security

- **Sign-in lockout:** 5 consecutive wrong passwords lock an account for 15 minutes
  (`429` with `Retry-After: 900`), even if the right password follows. The lock is stored
  in the database (`accounts.failed_login_count`, `locked_until`), so it holds across server
  instances. A successful sign-in or a password reset clears it. Unknown emails get the same
  responses (tracked in memory), so the lockout doesn't reveal which accounts exist, and each
  client address may fail 30 times per 15 minutes across all emails (per server instance).
- **Password reset:** `POST /api/v1/auth/password-reset/request {email}` always answers
  `202`. For an enabled account it emails a single-use `#reset=` link that expires after 30
  minutes; at most 3 links per account per hour, stored only as SHA-256 hashes.
  `POST /api/v1/auth/password-reset/confirm {token, password}` sets the password, cancels the
  account's other open links and clears any lockout. Pending (not yet approved) applicants
  get no email.
- **Expired sessions:** any signed-in request that returns `401` takes the app back to the
  sign-in screen with a message.

## Refills and secure messaging

- **Refill decisions:** a provider with access answers a pending refill with
  `PUT /api/v1/patients/{id}/refill-requests/{refillId}/decision {decision: APPROVED|DENIED, note}`.
  Approving uses one of the prescription's refills (none left → prescribe a renewal). A denial
  needs a note, which the patient sees. Each request is answered once.
- **In Basket:** `GET /api/v1/inbox/refill-requests` lists pending requests from all of the
  signed-in provider's patients, oldest first.
- **Messages:** `/api/v1/messages/threads` (list, start), `/threads/{id}` (read; marks it read)
  and `/threads/{id}/messages` (reply). A patient can write to providers on their care team; a
  provider can write to patients they own or were granted. If access is revoked, the provider
  loses the thread and the patient keeps a read-only copy. Messages are never edited or deleted.
- **Email alerts** say only that something is waiting. Health details never go in email.

## Lab results

- Providers with access enter results at `POST /api/v1/patients/{id}/results`: test name,
  collection time, preliminary or final, and up to 50 values with units and reference ranges.
  The server works out the flags: `H` above the range, `L` below it, and `A` for a non-numeric
  value marked abnormal (such as "Positive").
- **Release:** patients see a result only after a provider releases it, optionally with a note
  explaining it (`PUT …/results/{resultId}/release`). The patient gets a content-free email
  linking to `#results`. Opening a result as the patient marks it seen.
- **Corrections:** results are never deleted or edited. A preliminary result can be made final,
  and any result can be marked entered in error (`PUT …/status`), which hides it from everyone
  while keeping it in the database and the access log.

## Billing and payments

- Doctors and clinic staff with access bill a patient (`POST /api/v1/patients/{id}/bills`):
  description, service and due dates, amount in birr (stored as whole santim). Unpaid bills can
  be voided with a reason the patient sees. Bills are never deleted.
- Institutional bills additionally require active **ADMIN or BILLING** membership in the
  facility's active organization. Membership never grants patient access. Clinic bill/payment
  lists, voids, checks and recorded refunds respect this bill-level permission. Bills without
  a facility remain independent, manageable only by their original issuer; patients/accepted
  proxies retain access to their own bills. The clinic chooses from authorized institutions
  using `GET /api/v1/patients/{id}/bills/facilities`.
- Disabling a facility's billing workflow stops new institutional invoices and checkouts,
  not settlement of existing payments or authorized financial reconciliation.
- The patient pays through a hosted checkout (`POST …/bills/{billId}/payments`):
  **Chapa** in production (telebirr, CBE Birr, M-Pesa, cards and banks on Chapa's page), or a
  **sandbox** test checkout inside MyChart for development and CI. MyChart never sees a PIN or
  card number.
- **A bill is paid only when the gateway confirms it.** The return from checkout
  (`POST /api/v1/payments/{txRef}/check`) and Chapa's webhook (`POST /api/v1/payments/webhook`,
  HMAC-checked) only trigger a call to Chapa's verify API. Its amount, currency and reference must
  match the payment we started. Confirmations are idempotent.
- Each confirmed payment gets the next receipt number (`MC-<year>-<number>`, from a database
  sequence). The patient gets a receipt email and can print the receipt from Billing.

Configuration:

| Variable | Meaning |
|---|---|
| `MYCHART_PAYMENTS_PROVIDER` | `sandbox` (default) or `chapa` |
| `CHAPA_SECRET_KEY` | Chapa secret key (`CHASECK_TEST-…` for Chapa test mode) |
| `CHAPA_WEBHOOK_SECRET` | The webhook secret set in the Chapa dashboard |
| `CHAPA_BASE_URL` | Defaults to `https://api.chapa.co/v1` |

Set the Chapa webhook URL to `https://<your API host>/api/v1/payments/webhook`.

## Text messages (SMS)

- **Consent:** patients turn text alerts on themselves in their profile
  (`PUT /api/v1/patients/{id}/sms-preference`). The time of consent is kept, and changing the
  phone number turns texts off.
- **What gets texted:** a reminder for each booked visit in the next 24 hours, once per scheduled start time, and a
  short alert for a new message, released result, refill answer, bill or payment receipt.
  **Texts never contain health details or provider names.**
- **Outbox:** each text is stored with the change it announces and sent by a background job
  every 30 seconds. A failed send is retried up to 3 times. Patients and their primary doctor can
  see what was sent (`GET /api/v1/patients/{id}/texts`).
  Before every attempt, consent and the destination number are rechecked. Reminders also
  require the same future scheduled appointment. Ineligible texts become `CANCELLED`
  without calling the gateway; rescheduled times can receive a fresh reminder.
  `SENT` means the gateway accepted the text, not confirmed handset delivery.

| Variable | Meaning |
|---|---|
| `MYCHART_SMS_PROVIDER` | `log` (default: records texts, sends nothing) or `afromessage` |
| `AFROMESSAGE_TOKEN`, `AFROMESSAGE_IDENTIFIER_ID`, `AFROMESSAGE_SENDER` | AfroMessage account settings |
| `MYCHART_JOBS_ENABLED` | Background jobs; enable on exactly one instance |

## Family access and sharing

- **Family (proxy) access:** a patient, or their primary doctor (for example for a young child),
  invites a parent, adult child or caregiver by email (`POST /api/v1/patients/{id}/proxies`).
  The proxy accepts a single-use `#proxy=` link (valid 7 days) with a new or existing patient
  account, then switches between their own record and the family member's in the portal.
- A proxy can do what the patient can (book, message, request refills, see results, pay), but
  cannot give access to others or change sharing. Everything they open is in the patient's access
  log under the proxy's own email. The patient, the primary doctor or the proxy can end access.
- **Patient-controlled sharing:** patients choose which doctors can see their record
  (`PUT`/`DELETE /api/v1/access/patients/{id}/providers/{providerId}`), as the primary doctor
  can. The primary doctor can't be removed.

## Languages

- The patient portal and the sign-in screens are available in **English and Amharic (አማርኛ)**. The switch is
  on the sign-in page and in the portal header, and the choice is remembered on the device. Clinic screens stay
  in English.
- In Amharic, dates use the **Ethiopian calendar**. Anything not yet translated falls back to English.
  Translations live in `frontend/src/i18n/am.ts`, keyed by the English text.
- Patients choose the language of their **text messages** (`PUT /api/v1/patients/{id}/language`, `en` or `am`).
  Amharic reminders give the Ethiopian date and Ethiopian clock time (counted from 6 am), with the
  international time in brackets.
- ⚠️ The Amharic text was machine-drafted. Have a native speaker with clinical vocabulary review it before launch.

## Production

- `docker build -t mychart .` builds one image with the API and the web app, served from the same origin.
  The `prod` profile turns on the API with security headers (CSP, HSTS, frame denial, no referrer) and health
  probes (`/actuator/health/liveness` and `/readiness`, no details).
- `deploy/` has a single-server stack: PostgreSQL, the app, Caddy (automatic HTTPS) and nightly backups.
  Copy `deploy/.env.example` to `deploy/.env`, fill it in, and run `docker compose up -d --build`.
- The app **refuses to start in production** with development settings: the payment sandbox, a non-https
  address, missing email, or Chapa without a webhook secret.
- **Read [docs/RUNBOOK.md](docs/RUNBOOK.md) before going live.** It covers first deployment, settings, upgrades
  and rollback, backups and the restore drill, monitoring, incidents, and data protection (including Ethiopia's
  data-localization rule).

## Connected facilities (FHIR)

Facilities with their own EMR send records to `POST /fhir/r4` as FHIR R4 bundles, authenticated with a facility
key (`Authorization: Bearer mcfk_…`). Administrators set a facility to **Uses its own EMR** and issue keys under
**Facilities**. Imported entries keep their source facility and the EMR's id, and are read-only in MyChart. The
integration guide for hospital IT teams is [docs/CONNECTING.md](docs/CONNECTING.md).

Platform administrators can override clinical-record, scheduling, refill and billing authority
independently under **Facilities** (`NATIVE`, `EXTERNAL`, `DISABLED`; external billing is not
implemented and is rejected). Until configured, clinical/scheduling/refills inherit the
facility's record-system default, and billing remains native. Imported records stay read-only.
These settings do not assign a facility to independent native records.

FHIR imports now record durable attempt outcomes and latest per-resource source versions.
Identical resources replay safely; changed versioned resources require unambiguous, strictly
newer source timestamps. Facility administration shows recent attempts and freshness metadata.
See the [version and retry contract](docs/CONNECTING.md#10-workflow-authority-and-reliable-imports)
for limits, conflicts and source-side resubmission.

## Access log

Service operations marked `@Audited` write to the
append-only `access_events` table: who (account, email, role), what (action), which
patient and record, when, from which client IP, and whether it was ALLOWED or DENIED.
Denied method-authorization attempts on those operations are recorded too.

- An ALLOWED event commits in the **same database transaction** as the audited work.
  If audit persistence fails, both the mutation and event roll back; a failed operation
  does not leave a committed ALLOWED event. DENIED events use a separate transaction
  after rollback. Failure to record a denial is logged without hiding the denial.
  This does not make external gateway calls or other remote side effects transactional.
- On PostgreSQL a trigger rejects UPDATE, DELETE and TRUNCATE on `access_events`.
  The log has no foreign keys, so it outlives the records it describes.
- `GET /api/v1/patients/{patientId}/access-log?page=0&size=50` returns the newest
  entries first, to the patient themselves or the owning provider only. Shared
  providers, staff and platform administrators cannot read it. The client IP is
  not returned, and reading the log is not itself logged.
- Retention, export for investigations, and alerting on unusual access are not
  implemented yet.

## Initial API

The following local routes require role and record-level authorization.
Swagger UI remains blocked. Do not relax deny-by-default rules to restore
unscoped dashboard or Swagger access.

- `GET /api/v1/providers` - list providers
- `POST /api/v1/providers` - denied; providers are created only through application approval
- `GET /api/v1/providers/{providerId}/availability` - read weekly availability
- `PUT /api/v1/providers/{providerId}/availability` - replace weekly availability
- `POST /api/v1/providers/{providerId}/time-off` - block a future time range
- `GET /api/v1/providers/{providerId}/available-slots?date=2026-11-18` - list open slots for a local calendar date
- `GET /api/v1/providers/{providerId}/appointments` - list provider appointments
- `POST /api/v1/patients/{patientId}/appointments` - book one available provider slot
- `GET /api/v1/patients/{patientId}/appointments` - list a patient's appointments
- `POST /api/v1/patients/{patientId}/appointments/{appointmentId}/cancel` - cancel a future appointment
- `POST /api/v1/patients/{patientId}/appointments/{appointmentId}/reschedule` - move a future scheduled appointment; body `{"startsAt":"2026-12-07T06:30:00Z"}`; preserves patient/provider and rejects collisions
- `GET /api/v1/patients?page=0&size=20` - list patients
- `POST /api/v1/patients` - create a patient
- `GET /api/v1/patients/{id}` - get a patient
- `GET /api/v1/patients/{patientId}/encounters?page=0&size=20` - list that patient's encounters
- `GET /api/v1/patients/{patientId}/encounters/{encounterId}` - get one encounter
- `POST /api/v1/patients/{patientId}/encounters` - add an encounter to that patient

Creating a patient requires JSON like:

```json
{
  "givenName": "Alex",
  "familyName": "Example",
  "dateOfBirth": "1990-01-15"
}
```

Creating an encounter requires JSON like:

```json
{
  "encounterAt": "2026-11-17T09:30:00Z",
  "visitType": "Follow-up",
  "status": "SCHEDULED"
}
```

Provider weekly availability is expressed as local `Africa/Addis_Ababa` times. The initial slot duration is 30 minutes:

```json
{
  "windows": [
    {
      "dayOfWeek": "MONDAY",
      "startTime": "09:00:00",
      "endTime": "12:00:00"
    }
  ]
}
```

To book a returned slot, send the slot's `startsAt` instant:

```json
{
  "providerId": "00000000-0000-0000-0000-000000000001",
  "startsAt": "2026-11-23T06:00:00Z"
}
```

Clinical authorization and the scoped appointment frontend are implemented.
Staff overrides, appointment notifications, and care-team messaging remain out
of scope. Deletion, chart updates, medications, allergies, and clinical notes
require separately agreed data/access requirements. Continue testing
low-bandwidth and shared-device workflows before external exposure.

## Tests

Run the test suite with:

```powershell
.\mvnw.cmd test
```

To run the focused checks that do not need an external database:

```powershell
.\mvnw.cmd test '-Dtest=*ServiceTest,PasswordHasherTest,AuthenticationControllerTest,NonLocalSecurityTest,AccountMigrationTest,ProviderOnboardingIntegrationTest,ClinicalAccessIntegrationTest'
```

Authentication HTTP tests use the real Spring Security filter chain with a mocked
account repository; migration tests parse both engine changelogs and generate
account/onboarding/clinical SQL without connecting to a database. The onboarding
integration tests start the real application with a dedicated in-memory H2
database, run Liquibase and schema validation, and verify account persistence,
approval/denial, role restrictions, provider linking, and approval rollback.
The clinical integration tests exercise invitation SMTP capture/failure, expiry,
single-use and credential checks, transactional rollback, patient isolation,
provider sharing/revocation, explicit staff assignments, read-only roles, and
booking/rescheduling collisions. The appointment-flow test now includes real
security filters, CSRF, and a linked provider account.

Dashboard/navigation regression checks:

```powershell
.\mvnw.cmd test '-Dtest=ClinicalAccessIntegrationTest,AccountMigrationTest,ProductionProfileTest,LocalApiDocsTest'
```

The browser navigation checks use synthetic mocked API responses and the real
clinic UI. Start `npm run dev` in `frontend`, then in another frontend terminal:

```powershell
npm run e2e -- clinic-navigation.spec.ts
```

Set `E2E_BASE_URL` if Vite uses a port other than 5173. Install the Playwright Chromium browser with
`npx playwright install chromium` if it is missing.

Continuous integration (`.github/workflows/ci.yml`) runs the full backend suite
against a disposable PostgreSQL 16 database and type-checks/builds the frontend on
every pull request and on pushes to `develop` and `main`.

To run the full suite locally, start a disposable PostgreSQL database and set
`MYCHART_DB_URL`, `MYCHART_DB_USER`, and `MYCHART_DB_PASSWORD` as above, then run
`.\mvnw.cmd verify`.

The frontend production build passed. Live browser checks against disposable H2
and loopback SMTP capture verified provider approval, patient/staff acceptance,
wrong-recipient rejection, token-fragment removal, shared/read-only records,
staff schedule/time-off management, assignment, booking/rescheduling/cancellation,
grant revocation, session reload/logout, and 390px patient/provider layouts.
No real SMTP credentials or recipients were used. H2 and generated SQL do not
prove live PostgreSQL compatibility (CI covers that), inbox delivery, or production behavior.

The application-context and appointment-flow integration tests require a reachable PostgreSQL development database and the connection environment variables described above. The integration test uses synthetic records and rolls its data back, but Liquibase creates or updates schema objects. Run tests only against a dedicated development/test database, never a production database.
