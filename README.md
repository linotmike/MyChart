# MyChart

MyChart is intended to become an Ethiopia-focused care-management platform that connects medical providers and patients. The current proposed model has provider accounts invite patients to create accounts; the first product workflow is appointments. Low-bandwidth connections and shared devices are known design constraints.

The code currently contains a local-only patient, encounter, and appointment API prototype, a read-only frontend dashboard, and an initial backend account/session foundation. It is not a deployable service.

The authentication foundation supports a privately provisioned platform administrator and CSRF-protected session login/sign-out. Clinical endpoints are deliberately denied to every account until record-level authorization is implemented; login does not unlock the old prototype dashboard. Provider approvals, invitations, account linking, and frontend login are not implemented.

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

### Using PostgreSQL instead

The application includes both JDBC drivers. For a PostgreSQL development database, set these variables alongside its own username and password before running Maven:

```powershell
$env:MYCHART_DB_PLATFORM = "postgresql"
$env:MYCHART_DB_URL = "jdbc:postgresql://localhost:5432/mychart_db"
```

`MYCHART_DB_PLATFORM` selects the Liquibase changelog and must match the database in `MYCHART_DB_URL`: use `mysql` (the default) or `postgresql`. Spring Boot selects the driver from the JDBC URL. Each database has its own changelog: future schema changes must be added to both and tested against both engines. Changing these settings **does not migrate data** between databases; moving existing records requires a separately planned and verified data migration. PostgreSQL startup and schema validation have not yet been tested on this project.

The default `local` profile binds the server to `127.0.0.1:8080` and runs the selected Liquibase migrations on startup. Hibernate validates the schema; it does not create or update tables. API controllers are active only under the `local` profile. The session endpoints are available locally; all clinical endpoints are denied pending authorization. Non-local profiles deny all HTTP requests. Use synthetic data on a trusted local machine only; do not expose this profile to a network or use it for real patient information.

## Local account and session foundation

The agreed onboarding model is:

- Platform administrators review provider applications; providers cannot approve themselves.
- Approved providers invite patients and explicitly grant staff access.
- Staff see only assigned patients; patients see only their own records.
- Platform administrators manage accounts/approvals without routine clinical-record access.

These permissions are a design agreement, not implemented clinical authorization.
The first account can be provisioned only when the `accounts` table is empty.
In your own PowerShell session, set `MYCHART_BOOTSTRAP_EMAIL` to a synthetic
administrator email and read `MYCHART_BOOTSTRAP_PASSWORD` privately using the
`Read-Host -AsSecureString` pattern above. The password must contain at least
12 characters and at most 72 UTF-8 bytes. Start the backend once, then remove
both bootstrap variables from your shell immediately. A restart with bootstrap
variables still set fails rather than resetting an existing password. There is
no public registration endpoint, default account, or checked-in password.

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
Password recovery, brute-force/rate-limit protections, distributed sessions,
provider approvals, invitations, and frontend login remain future work.
This is a local foundation, not production authentication certification.

Before any real-world pilot in Ethiopia, confirm applicable health-data, privacy, hosting, and operational requirements with qualified local stakeholders. This prototype does not claim regulatory compliance.

## Local provider dashboard

The React/TypeScript frontend is in `frontend/` and needs Node.js and npm. Start the backend with the local profile, then in a second terminal run:

```powershell
cd frontend
npm install
npm run dev
```

Open the localhost URL printed by Vite. Its local-only development proxy forwards `/api` requests to `127.0.0.1:8080`; do not expose this proxy or backend to a network. The dashboard was built to show providers, upcoming appointments, and all local patients, but these calls are now intentionally blocked. It has no login screen or provider-scoped patient access yet. Use synthetic data only. Run `npm run build` in `frontend/` to type-check and build the UI.

## Related project reviewed

The separate `a_java_apps/cms` codebase is a home-services booking marketplace, not a medical system. Its appointment scheduling and availability patterns may be useful references, but its customer/business model, database setup, authentication approach, and domain entities should not be copied directly into MyChart. Adapt the appointment lifecycle to clinic/provider workflows and review security, privacy, and local operational requirements before adding real patient data.

## Initial API

The following prototype routes still exist, but are deliberately denied by the
security filter chain. Swagger UI is also blocked at this milestone. Do not
relax the deny-by-default rules just to restore dashboard or Swagger access.

- `GET /api/v1/providers` - list providers
- `POST /api/v1/providers` - create a synthetic provider
- `GET /api/v1/providers/{providerId}/availability` - read weekly availability
- `PUT /api/v1/providers/{providerId}/availability` - replace weekly availability
- `POST /api/v1/providers/{providerId}/time-off` - block a future time range
- `GET /api/v1/providers/{providerId}/available-slots?date=2026-11-18` - list open slots for a local calendar date
- `GET /api/v1/providers/{providerId}/appointments` - list provider appointments
- `POST /api/v1/patients/{patientId}/appointments` - book one available provider slot
- `GET /api/v1/patients/{patientId}/appointments` - list a patient's appointments
- `POST /api/v1/patients/{patientId}/appointments/{appointmentId}/cancel` - cancel a future appointment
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

Before granting access to these controllers, implement and test provider approvals, patient invitations/account linking, explicit staff assignments, and organization- and patient-level authorization. Then connect frontend login and the scoped appointment workflow. Appointment rescheduling, staff confirmation/override, and notifications are not implemented. Design the eventual client for low-bandwidth use and shared devices. Deletion, chart updates, medications, allergies, and clinical notes are intentionally out of scope until their data and access requirements are agreed.

## Tests

Run the test suite with:

```powershell
.\mvnw.cmd test
```

To run the checks that do not need a database:

```powershell
.\mvnw.cmd test '-Dtest=*ServiceTest,PasswordHasherTest,AuthenticationControllerTest,NonLocalSecurityTest,AccountMigrationTest'
```

Authentication HTTP tests use the real Spring Security filter chain with a mocked
account repository; migration tests parse both engine changelogs and generate
account-table SQL without connecting to a database. They do not verify live
database persistence or deployed cookie/timeout behavior. The appointment-flow
integration test explicitly excludes security filters to test the scheduling
prototype alone; it is not proof that those HTTP endpoints are accessible.

The application-context and appointment-flow integration tests require a reachable development database and the connection environment variables described above. The integration test uses synthetic records and rolls its data back, but Liquibase creates or updates schema objects. Run tests only against a dedicated development/test database, never a production database.
