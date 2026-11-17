# MyChart

MyChart is intended to become an Ethiopia-focused care-management platform that connects medical providers and patients. The current proposed model has provider accounts invite patients to create accounts; the first product workflow is appointments. Low-bandwidth connections and shared devices are known design constraints.

The code currently contains a local-only patient, encounter, and appointment API prototype. It has no provider or patient login, invitation flow, clinic authorization, or frontend, so it is not a deployable service.

## Requirements

- JDK 23
- PostgreSQL
- Maven Wrapper (`mvnw.cmd` on Windows)

## Local setup

Create a local PostgreSQL database and user, then set the database password in the environment before starting the application:

```powershell
$env:MYCHART_DB_PASSWORD = "your-local-database-password"
.\mvnw.cmd spring-boot:run
```

Optional: set `MYCHART_DB_USER` if the local database username is not `mychart_user`.

The default `local` profile binds the server to `127.0.0.1:8080` and runs Liquibase migrations on startup. Hibernate validates the schema; it does not create or update tables. The local API controllers are intentionally active only under the `local` profile. They do not have authentication yet and must only be used with synthetic data on a trusted local machine. Do not expose this profile to a network or use it for real patient information.

Before any real-world pilot in Ethiopia, confirm applicable health-data, privacy, hosting, and operational requirements with qualified local stakeholders. This prototype does not claim regulatory compliance.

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

The application-context test requires a reachable local PostgreSQL database and `MYCHART_DB_PASSWORD` to be set, as described above.
