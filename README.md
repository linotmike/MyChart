# MyChart

MyChart is intended to become an Ethiopia-focused care-management platform that connects medical providers and patients. The current proposed model has provider accounts invite patients to create accounts; the first product workflow is appointments. Low-bandwidth connections and shared devices are known design constraints.

The code contains a local-only care workspace, administrator application review, provider-account linking, emailed patient/staff invitations, explicit care-team grants, record-level clinical authorization, and a staff-assisted doctor dashboard. It is not a deployable service.

The authentication foundation supports a privately provisioned platform administrator and CSRF-protected session login/sign-out. Provider applications create disabled accounts; administrator approval creates a linked provider record and enables login. Clinical endpoints now require both an allowed role and database-backed patient/provider permissions. Platform administrators cannot access clinical records.

## Requirements

- JDK 23
- MySQL with a `mychart_db` database (or PostgreSQL when configured as below)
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

Create a local MySQL database and a dedicated development user with privileges to create and modify tables in that database. Set the username and password in your own PowerShell session before starting the application. Spring Boot's standard datasource environment variables override values in profile files. Do not paste credentials into chat or commit them to the project:

```powershell
$env:SPRING_DATASOURCE_USERNAME = "your-local-database-user"
$securePassword = Read-Host "MySQL password" -AsSecureString
$passwordPtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($securePassword)
try {
    $env:SPRING_DATASOURCE_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($passwordPtr)
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($passwordPtr)
}
.\mvnw.cmd spring-boot:run
```

The default connection is `localhost:3306/mychart_db`. Set `MYCHART_DB_URL` to a MySQL JDBC URL if your local server uses a different address or port. For development and production profiles, `MYCHART_DB_URL` must be supplied. The checked-in configuration uses `MYCHART_DB_USER` and `MYCHART_DB_PASSWORD` placeholders; the standard Spring environment variables above override datasource settings in all profiles. Configure the JDBC connection's session timezone as UTC; the default local URL does so. Remove the password from your shell when finished with `Remove-Item Env:SPRING_DATASOURCE_PASSWORD`.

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

### Using PostgreSQL instead

The application includes both JDBC drivers. For a PostgreSQL development database, set these variables alongside its own username and password before running Maven:

```powershell
$env:MYCHART_DB_PLATFORM = "postgresql"
$env:MYCHART_DB_URL = "jdbc:postgresql://localhost:5432/mychart_db"
```

`MYCHART_DB_PLATFORM` selects the Liquibase changelog and must match the database in `MYCHART_DB_URL`: use `mysql` (the default) or `postgresql`. Spring Boot selects the driver from the JDBC URL. Each database has its own changelog: future schema changes must be added to both and tested against both engines. Changing these settings **does not migrate data** between databases; moving existing records requires a separately planned and verified data migration. PostgreSQL startup and schema validation have not yet been tested on this project.

The default `local` profile binds the server to `127.0.0.1:8080` and runs the selected Liquibase migrations on startup. Hibernate validates the schema; it does not create or update tables. API controllers are active only under the `local` profile. Clinical endpoints are permission-scoped; Swagger remains denied. Non-local profiles deny all HTTP requests. Use synthetic data on a trusted local machine only; do not expose this profile to a network or use it for real patient information.

## Local account and session foundation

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

Use the same origin throughout. Sessions are server-side/in-memory, rotate IDs
on login, expire after 15 minutes of inactivity, and are lost on server restart.
Cookies are HttpOnly, SameSite=Strict, and cookie-only (no URL session IDs).
Secure cookies are the default; only loopback local HTTP disables Secure.
CSRF protection remains enabled. Authentication responses are not cacheable.
Password recovery, brute-force/rate-limit protections, and distributed sessions
remain future work.
This is a local foundation, not production authentication certification.

Before any real-world pilot in Ethiopia, confirm applicable health-data, privacy, hosting, and operational requirements with qualified local stakeholders. This prototype does not claim regulatory compliance.

## Local provider onboarding

The React/TypeScript frontend is in `frontend/` and needs Node.js and npm. Start the backend with the local profile, then in a second terminal run:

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

## Staff-assisted doctor dashboard

Doctors and staff have four doctor-specific sections:

- Today's scheduled appointments, using Africa/Addis_Ababa calendar dates.
- Upcoming scheduled appointments from tomorrow through the next 30 calendar days.
- Manually flagged items needing review, with NORMAL/HIGH priorities, optional
  staff context, and an optional appointment reference.
- Recent cancellations/reschedules: the latest change per appointment within
  the last seven days, not a complete activity history. Legacy change times are
  not fabricated, and rescheduling to the same start does not create activity.

Staff can work for multiple doctors using one account. The dashboard doctor
selector also controls the schedule view. Membership alone does not reveal
patients: staff need an assignment to that exact doctor/patient combination.
Doctors see only their currently linked patients. Revocation removes access on
subsequent requests; patients and administrators cannot access dashboard routes
or flag/review controls.

The review queue supports open/reviewed views, priority ordering, and a
server-side HIGH-only filter applied to both results and pagination totals.
Doctors and authorized staff can mark items reviewed. Creator/reviewer identities
and timestamps are server-derived; completed items cannot be reopened or
overwritten, and repeat completion returns HTTP 409. Manual priorities affect
presentation, not clinical access or medical decisions. Record buttons retrieve
the authorized patient even when outside the current patient-list page.

All routes require the existing session/role/record checks; mutations also require
a fresh CSRF token:

| Endpoint | Purpose |
| --- | --- |
| `GET /api/v1/dashboard/providers/{providerId}` | Today/upcoming/recent-change overview |
| `GET /api/v1/dashboard/providers/{providerId}/review-items?reviewed=false&highOnly=false&page=0&size=10` | Scoped review queue; page >= 0, size 1-100 |
| `POST /api/v1/dashboard/providers/{providerId}/patients/{patientId}/review-items` | Flag information for review; HTTP 201 |
| `POST /api/v1/dashboard/review-items/{itemId}/review` | Complete authorized review |

Flag bodies contain `priority`, `summary` (nonblank, at most 240 characters),
optional `details` (at most 1000 characters), and optional `appointmentId`.
An appointment reference must belong to both the specified patient and doctor.
Notes are plain text, not HTML. This is not care-team messaging.

## Related project reviewed

The separate `a_java_apps/cms` codebase is a home-services booking marketplace, not a medical system. Its appointment scheduling and availability patterns may be useful references, but its customer/business model, database setup, authentication approach, and domain entities should not be copied directly into MyChart. Adapt the appointment lifecycle to clinic/provider workflows and review security, privacy, and local operational requirements before adding real patient data.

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
account/onboarding/clinical/dashboard SQL without connecting to a database. The onboarding
integration tests start the real application with a dedicated in-memory H2
database, run Liquibase and schema validation, and verify account persistence,
approval/denial, role restrictions, provider linking, and approval rollback.
The clinical integration tests exercise invitation SMTP capture/failure, expiry,
single-use and credential checks, transactional rollback, patient isolation,
provider sharing/revocation, explicit staff assignments, read-only roles, and
booking/rescheduling collisions, dashboard date windows, scoped multi-doctor
queues, HIGH-only pagination totals, review completion/revocation, and appointment
reference validation. The appointment-flow test now includes real
security filters, CSRF, and a linked provider account.

The full suite passed 38 tests with isolated H2 databases, using:

```powershell
.\mvnw.cmd test '-Dspring.datasource.url=jdbc:h2:mem:publishing-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1' '-Dspring.datasource.username=sa' '-Dspring.datasource.password=' '-Dspring.liquibase.change-log=classpath:db/changelog/db.changelog-postgresql.yaml' '-DMYCHART_BOOTSTRAP_EMAIL=' '-DMYCHART_BOOTSTRAP_PASSWORD='
```

The frontend production build passed. Live browser checks against disposable H2
and loopback SMTP capture verified provider approval, patient/staff acceptance,
wrong-recipient rejection, token-fragment removal, shared/read-only records,
staff schedule/time-off management, assignment, booking/rescheduling/cancellation,
grant revocation, session reload/logout, and 390px patient/provider layouts.
No real SMTP credentials or recipients were used. H2 and generated SQL do not
prove live MySQL/PostgreSQL compatibility, inbox delivery, or production behavior.

The dashboard changes passed 22 affected backend tests (clinical access,
migrations, appointment service/flow, authentication, and non-local security)
against disposable H2, plus the frontend production build. Additional live
browser checks verified all four section counts, manual appointment flags,
HIGH/open/reviewed filters, doctor/staff completion audit, multi-doctor isolation,
membership revocation, patient/admin control exclusion, off-page record drilldown,
authenticated reload, and no horizontal overflow at 390px. These are targeted
checks, not a new full-suite or live MySQL/PostgreSQL certification.

The application-context and appointment-flow integration tests require a reachable development database and the connection environment variables described above. The integration test uses synthetic records and rolls its data back, but Liquibase creates or updates schema objects. Run tests only against a dedicated development/test database, never a production database.
