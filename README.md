# MyChart

MyChart is intended to become an Ethiopia-focused care-management platform that connects medical providers and patients. The current proposed model has provider accounts invite patients to create accounts; the first product workflow is appointments. Low-bandwidth connections and shared devices are known design constraints.

The code currently contains a local-only patient, encounter, and appointment API prototype. It has no provider or patient login, invitation flow, clinic authorization, or frontend, so it is not a deployable service.

The authentication foundation includes a password-hashing component, but it is not yet connected to accounts or endpoints. It does not protect the prototype APIs. The intended flow is administrator review of provider applications, followed by patient invitations and explicit provider-granted staff access.

## Requirements

- JDK 23
- MySQL with a `mychart_db` database (or PostgreSQL when configured as below)
- Maven Wrapper (`mvnw.cmd` on Windows)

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

The default `local` profile binds the server to `127.0.0.1:8080` and runs the selected Liquibase migrations on startup. Hibernate validates the schema; it does not create or update tables. The local API controllers are intentionally active only under the `local` profile. They do not have authentication yet and must only be used with synthetic data on a trusted local machine. Do not expose this profile to a network or use it for real patient information.

Before any real-world pilot in Ethiopia, confirm applicable health-data, privacy, hosting, and operational requirements with qualified local stakeholders. This prototype does not claim regulatory compliance.

## Local provider dashboard

The React/TypeScript frontend is in `frontend/` and needs Node.js and npm. Start the backend with the local profile, then in a second terminal run:

```powershell
cd frontend
npm install
npm run dev
```

Open the localhost URL printed by Vite. Its local-only development proxy forwards `/api` requests to `127.0.0.1:8080`; do not expose this proxy or backend to a network. The dashboard reads providers, upcoming appointments for the selected provider, and a paginated list of **all** local patients. Patient-to-provider access restrictions, login, and patient names on appointment responses do not exist yet. Use synthetic data only. Run `npm run build` in `frontend/` to type-check and build the UI.

## Related project reviewed

The separate `a_java_apps/cms` codebase is a home-services booking marketplace, not a medical system. Its appointment scheduling and availability patterns may be useful references, but its customer/business model, database setup, authentication approach, and domain entities should not be copied directly into MyChart. Adapt the appointment lifecycle to clinic/provider workflows and review security, privacy, and local operational requirements before adding real patient data.

## Initial API

The Swagger UI is available at `http://localhost:8080/swagger-ui/index.html` while running locally.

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

Before enabling these controllers outside the local profile, implement and test provider/patient authentication, invitation and account-linking flows, and organization- and patient-level authorization. Appointment rescheduling, staff confirmation/override, and notifications are not implemented. Design the eventual client for low-bandwidth use and shared devices. Deletion, chart updates, medications, allergies, and clinical notes are intentionally out of scope until their data and access requirements are agreed.

## Tests

Run the test suite with:

```powershell
.\mvnw.cmd test
```

The application-context and appointment-flow integration tests require a reachable development database and the connection environment variables described above. The integration test uses synthetic records and rolls its data back, but Liquibase creates or updates schema objects. Run tests only against a dedicated development/test database, never a production database.
