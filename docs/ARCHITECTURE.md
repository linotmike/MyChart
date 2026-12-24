# MyChart Ethiopia: architecture, ERD and data dictionary

Baseline: `develop` at `9b34127`, assessed **2026-12-22**.
Updated for the reliability and institutional-foundation implementations based on `ede8474`.
Current local verification: 161 backend tests (one PostgreSQL-only skip), eight mocked-API browser
scenarios and frontend production build. These are not production/partner acceptance.
These diagrams describe the inspected implementation, not a completed commercial
target. Proposed additions are labeled separately. Exact physical columns,
foreign keys and indexes remain defined by the
[Liquibase master](../src/main/resources/db/changelog/db.changelog-master.yaml)
and its included changesets; Java scalar UUID references are not automatically
database foreign keys.

See [launch assessment/backlog](LAUNCH_READINESS.md) for priorities and gates.

## 1. Current modular-monolith architecture

```mermaid
flowchart TB
    Patient[Patient or accepted family proxy]
    Clinic[Provider or assigned staff]
    Admin[Platform or organization administrator]
    UI[React and TypeScript portals]
    Session[Spring session and CSRF security]
    API[Versioned API controllers]
    Auth[ClinicalAccess, OrganizationAccess and BillingAccess]
    Domains[Transactional services and repositories]
    Audit[Shared business and ALLOWED audit transaction; independent DENIED log]
    DB[(PostgreSQL)]
    EMR[Connected institution EMR]
    FHIR[Stateless facility-key FHIR R4 API]
    Connect[Import, identity mapping and facility Tasks]
    Jobs[Single-instance scheduled jobs]
    SMS[SMS outbox and gateway]
    Email[After-commit email alerts]
    Pay[Payment gateway verification]
    Edge[Caddy HTTPS]
    Backup[Scheduled pg_dump]
    Patient --> UI
    Clinic --> UI
    Admin --> UI
    UI --> Edge --> Session --> API --> Auth --> Domains --> DB
    API --> Audit --> DB
    EMR --> Edge --> FHIR --> Connect --> DB
    Domains --> Connect
    Domains --> SMS
    Domains --> Email
    Domains --> Pay
    Jobs --> SMS
    Jobs --> Pay
    DB --> Backup
```

One application instance is the supported deployment model. Sessions, address
throttling and scheduled work are not coordinated for horizontal scaling.
Migration/backup owner and runtime app roles are separated in deployment.
Caddy, application, PostgreSQL and backup containers are defined in
[compose](../deploy/docker-compose.yml).

Current domain packages include `connect`, `identity`, `organizations`,
`twostep`, `audit`, `payments` and `sms`, alongside shared layered controllers,
services, repositories, models and DTOs. Preserve this structure while clarifying
boundaries; no package rewrite or microservice split is required for the pilot.

## 2. Current external integration data flow

```mermaid
sequenceDiagram
    participant A as Platform administrator
    participant E as Institution EMR
    participant F as FHIR API
    participant I as Import and identity services
    participant D as PostgreSQL
    participant P as Patient portal
    A->>D: Configure EXTERNAL facility and hashed integration key
    E->>F: Bearer key and transaction or batch Bundle
    F->>I: Authenticated facility context
    I->>D: Start durable import attempt
    I->>D: Lock facility; check workflow authority and latest source version
    I->>D: Match facility identifiers and source resource IDs
    I->>D: Propose identity review rather than merge by Fayda or name
    I->>D: Atomically store mapped records and latest source state
    I->>D: Record completion or separate failure
    I-->>E: Response Bundle or OperationOutcome
    P->>D: Authorized API reads through services
    D-->>P: Source-tagged records and pending requests
    P->>D: Create appointment, cancellation or refill request
    E->>F: Search or read facility-scoped Tasks
    F-->>E: Requests with external patient and focus references
    E->>F: Update Task status and note
    F->>D: Store answer and applicable refill decision
    D-->>P: Updated request state
```

The portal does not connect directly to PostgreSQL: diagram arrows abbreviate
authenticated API/service access. No unsolicited push to a vendor EMR, universal
FHIR server, official national profile conformance or actual partner validation
is implied. [CONNECTING](CONNECTING.md) specifies the current subset.

Current limitations: no durable generic inbound event ledger, external-version
ordering, synchronization checkpoint/conflict store or replay/dead-letter
administration. Source IDs are preserved, but mapped updates replace current
values. Provider email matching requires facility affiliation; unlinked external
clinicians can be represented by source-scoped shadow provider records.

## 3. Current ERD

The following are logical relationship diagrams, including scalar references.
They do not imply all arrows have a physical foreign key or all historical
relationships are mandatory. Optional account/owner/source links preserve legacy
and imported records.

### Identity, organizations and access

```mermaid
erDiagram
    accounts ||--o{ providers : linked_account
    accounts ||--o{ patients : portal_account
    accounts ||--o{ provider_applications : application_account
    accounts ||--o{ organization_members : member_account
    organizations ||--o{ organization_members : membership
    organizations ||--o{ facilities : operates
    providers ||--o{ provider_facility_affiliations : works_at
    facilities ||--o{ provider_facility_affiliations : affiliation
    providers ||--o{ patients : primary_owner
    patients ||--o{ patient_provider_grants : grants
    providers ||--o{ patient_provider_grants : shared_provider
    accounts ||--o{ staff_memberships : staff
    providers ||--o{ staff_memberships : clinic
    patients ||--o{ staff_assignments : assigned_patient
    accounts ||--o{ staff_assignments : assigned_staff
    providers ||--o{ staff_assignments : assigned_provider
    patients ||--o{ patient_proxies : represented_patient
    accounts ||--o{ patient_proxies : representative
    patients ||--o{ patient_identifiers : identifier
    facilities ||--o{ patient_identifiers : namespace_scope
    patients ||--o{ patient_identity_matches : newer_or_candidate
    patient_identity_matches ||--o{ patient_merges : decision_history
    accounts ||--o| account_two_step : authenticator
    accounts ||--o{ two_step_recovery_codes : recovery
    accounts ||--o{ password_reset_tokens : reset
```

The `patients.account_id` link and provider account link are unique where present;
the diagram shows optional linkage, not permission to attach multiple patient
records to the same account. Identity merge history retains both source and
target patients. Accepted family access is not organization membership.

### Scheduling, clinical records and communication

```mermaid
erDiagram
    patients ||--o{ encounters : visits
    patients ||--o{ appointments : appointments
    providers ||--o{ appointments : scheduled_provider
    providers ||--o{ provider_availability : weekly_windows
    providers ||--o{ provider_time_off : blocked_windows
    patients ||--o{ allergies : allergies
    patients ||--o{ conditions : conditions
    patients ||--o{ medications : prescriptions
    providers ||--o{ medications : prescriber
    medications ||--o{ refill_requests : refill
    patients ||--o{ refill_requests : requesting_patient
    patients ||--o{ lab_results : reports
    lab_results ||--o{ lab_result_components : ordered_components
    patients ||--o{ doctor_review_items : flags
    providers ||--o{ doctor_review_items : review_queue
    appointments ||--o{ doctor_review_items : optional_context
    patients ||--o{ message_threads : conversations
    providers ||--o{ message_threads : participant
    message_threads ||--o{ messages : messages
    patients ||--o{ sms_messages : outbox
    facilities ||--o{ appointments : optional_source
    facilities ||--o{ encounters : optional_source
    facilities ||--o{ medications : optional_source
    facilities ||--o{ lab_results : optional_source
```

Source links also apply to imported providers, allergies and conditions. A
performing laboratory and a source facility are different relationships.
Encounter author/clinical-provider attribution is not a complete signed-note model.

### Integration, finance and audit

```mermaid
erDiagram
    facilities ||--o{ integration_clients : integration_keys
    facilities ||--o{ integration_imports : attempt_history
    facilities ||--o{ integration_resource_versions : latest_source_state
    facilities ||--o{ facility_requests : owning_institution
    patients ||--o{ facility_requests : requested_for
    appointments ||--o{ facility_requests : cancellation_context
    medications ||--o{ facility_requests : refill_medication
    refill_requests ||--o{ facility_requests : refill_context
    patients ||--o{ activation_codes : account_activation
    patients ||--o{ bills : billed_patient
    facilities ||--o{ bills : optional_facility
    bills ||--o{ payments : attempts
    payments ||--o{ payment_events : immutable_history
    accounts ||--o{ access_events : logical_actor
    patients ||--o{ access_events : logical_patient
```

`access_events` preserves scalar actor/patient/resource identity without enforcing
all of those as live object relationships. Receipt numbers use the separate
`receipt_number_seq` sequence.

## 4. Current data dictionary and relationship inventory

There are **42 application tables** in the included changelogs (40 at the assessed baseline),
including the lab component collection table; Liquibase bookkeeping is excluded.
The linked changelogs contain the exact column types, nullability and all
constraints/indexes. This dictionary summarizes every table, its principal links
and authority; it is not a proposed additional schema.

| Table | Meaning, principal links and authoritative state | Schema source |
|---|---|---|
| `accounts` | Email-based account, password hash, role/enabled and lockout state; shared account identity | [accounts](../src/main/resources/db/changelog/db.changelog-accounts.yaml), [account security](../src/main/resources/db/changelog/db.changelog-account-security.yaml) |
| `providers` | Optional unique account; clinical display name and optional external source ID/facility | [core](../src/main/resources/db/changelog/db.changelog-core.yaml), [onboarding](../src/main/resources/db/changelog/db.changelog-provider-onboarding.yaml), [connected](../src/main/resources/db/changelog/db.changelog-connected-mode.yaml) |
| `patients` | Global UUID, names/DOB, optional owner/account/Fayda/phone, preferences and logical merged target; never one organization-owned identity | [core](../src/main/resources/db/changelog/db.changelog-core.yaml), [clinical access](../src/main/resources/db/changelog/db.changelog-clinical-access.yaml), [identity review](../src/main/resources/db/changelog/db.changelog-identity-review.yaml) |
| `provider_applications` | Disabled applicant account, application status and review metadata | [onboarding](../src/main/resources/db/changelog/db.changelog-provider-onboarding.yaml) |
| `organizations` | Institution/operator group, kind/status; administrative boundary | [organizations](../src/main/resources/db/changelog/db.changelog-organizations.yaml) |
| `organization_members` | Unique organization/account, role/active, addition/removal metadata | [organizations](../src/main/resources/db/changelog/db.changelog-organizations.yaml) |
| `facilities` | Operator organization, type/ownership/geography/license/status, record-system defaults/result release and nullable clinical/scheduling/refill/billing authority overrides | [facilities](../src/main/resources/db/changelog/db.changelog-facilities.yaml), [connected](../src/main/resources/db/changelog/db.changelog-connected-mode.yaml), [organizations](../src/main/resources/db/changelog/db.changelog-organizations.yaml), [institutional foundations](../src/main/resources/db/changelog/db.changelog-institutional-foundations.yaml) |
| `provider_facility_affiliations` | Provider/facility relationship; supports directory and external clinician mapping, not patient permission | [facilities](../src/main/resources/db/changelog/db.changelog-facilities.yaml) |
| `patient_provider_grants` | Unique patient/provider explicit additional care relationship | [clinical access](../src/main/resources/db/changelog/db.changelog-clinical-access.yaml) |
| `staff_memberships` | Unique provider/staff-account clinic membership, distinct from patient assignment | [clinical access](../src/main/resources/db/changelog/db.changelog-clinical-access.yaml) |
| `staff_assignments` | Patient/provider/staff permission context, not an organization-wide patient grant | [clinical access](../src/main/resources/db/changelog/db.changelog-clinical-access.yaml) |
| `invitations` | Patient/staff invitation context, recipient and hashed token with expiry/send/use/revocation state | [clinical access](../src/main/resources/db/changelog/db.changelog-clinical-access.yaml) |
| `patient_proxies` | Patient, invited/accepted proxy account, relationship, hashed invitation, acceptance/revocation history | [family access](../src/main/resources/db/changelog/db.changelog-family-access.yaml) |
| `password_reset_tokens` | Account recovery token hash, expiry/use state | [account security](../src/main/resources/db/changelog/db.changelog-account-security.yaml) |
| `account_two_step` | Per-account encrypted TOTP setup/enable/replay state | [two-step](../src/main/resources/db/changelog/db.changelog-two-step.yaml) |
| `two_step_recovery_codes` | Account-bound hashed one-use recovery codes | [two-step](../src/main/resources/db/changelog/db.changelog-two-step.yaml) |
| `patient_identifiers` | Patient/facility/system/value; facility resource IDs and MRNs, not globally unique MRNs | [connected](../src/main/resources/db/changelog/db.changelog-connected-mode.yaml) |
| `patient_identity_matches` | Newer/candidate patient, source facility, reason/claimed identity and administrative decision | [identity review](../src/main/resources/db/changelog/db.changelog-identity-review.yaml) |
| `patient_merges` | Match, source/target patient IDs, moved-row history, deciding/undo actor/time | [identity review](../src/main/resources/db/changelog/db.changelog-identity-review.yaml) |
| `activation_codes` | Patient-bound hashed activation code and expiry/use; no email invitation required to obtain a code | [connected requests](../src/main/resources/db/changelog/db.changelog-connected-requests.yaml) |
| `integration_clients` | Facility-scoped issued key hash/prefix, usage/revocation; no generic vendor connection/job ledger | [connected](../src/main/resources/db/changelog/db.changelog-connected-mode.yaml) |
| `integration_imports` | Facility FK, Bundle type, PROCESSING/SUCCEEDED/PARTIAL/FAILED, start/finish times, durable accepted/rejected counters and safe error code; no payload archive | [institutional foundations](../src/main/resources/db/changelog/db.changelog-institutional-foundations.yaml) |
| `integration_resource_versions` | Facility FK and unique facility/type/external-id source state, opaque version, optional source timestamp, canonical hash, mapped location and import time; latest state only | [institutional foundations](../src/main/resources/db/changelog/db.changelog-institutional-foundations.yaml) |
| `facility_requests` | Facility/patient, request kind/state/details/answer and optional appointment/medication/refill; outbound Task state | [connected requests](../src/main/resources/db/changelog/db.changelog-connected-requests.yaml) |
| `provider_availability` | Provider, weekday/local-time recurring slot window | [core](../src/main/resources/db/changelog/db.changelog-core.yaml) |
| `provider_time_off` | Provider, bounded blocked interval and reason | [core](../src/main/resources/db/changelog/db.changelog-core.yaml) |
| `appointments` | Patient/provider interval/status; optional external source and latest local cancellation/reschedule snapshot | [core](../src/main/resources/db/changelog/db.changelog-core.yaml), [connected](../src/main/resources/db/changelog/db.changelog-connected-mode.yaml), [dashboard](../src/main/resources/db/changelog/db.changelog-doctor-dashboard.yaml) |
| `encounters` | Patient, activity time/type/status and optional external source; not complete note/vitals/signature storage | [core](../src/main/resources/db/changelog/db.changelog-core.yaml), [connected](../src/main/resources/db/changelog/db.changelog-connected-mode.yaml) |
| `allergies` | Patient, substance/reaction/severity/status, recorder and source identity | [clinical record](../src/main/resources/db/changelog/db.changelog-clinical-record.yaml), [connected](../src/main/resources/db/changelog/db.changelog-connected-mode.yaml) |
| `conditions` | Patient, clinical name/ICD-10/onset/status, recorder and source identity | [clinical record](../src/main/resources/db/changelog/db.changelog-clinical-record.yaml), [connected](../src/main/resources/db/changelog/db.changelog-connected-mode.yaml) |
| `medications` | Patient/prescriber, dose/instructions/start/status/refill count and optional external source; not dispensing inventory | [clinical record](../src/main/resources/db/changelog/db.changelog-clinical-record.yaml), [connected](../src/main/resources/db/changelog/db.changelog-connected-mode.yaml) |
| `refill_requests` | Medication/patient/requesting account, pending/decision metadata and provider; local or connected answer workflow | [clinical record](../src/main/resources/db/changelog/db.changelog-clinical-record.yaml), [messaging](../src/main/resources/db/changelog/db.changelog-messaging.yaml) |
| `lab_results` | Patient/orderer/performer, collection/status/release/view state, note/source identity | [lab results](../src/main/resources/db/changelog/db.changelog-lab-results.yaml), [connected](../src/main/resources/db/changelog/db.changelog-connected-mode.yaml) |
| `lab_result_components` | Ordered result components, values/units/reference ranges/flags; collection parent `result_id` | [lab results](../src/main/resources/db/changelog/db.changelog-lab-results.yaml) |
| `doctor_review_items` | Provider/patient, optional appointment, manual priority/context, immutable creator/reviewer timestamps | [dashboard](../src/main/resources/db/changelog/db.changelog-doctor-dashboard.yaml) |
| `message_threads` | Patient/provider conversation, subject/read state; authorization follows active care relationship | [messaging](../src/main/resources/db/changelog/db.changelog-messaging.yaml) |
| `messages` | Thread, author/account/time and message body; clinical content stays in authenticated portal | [messaging](../src/main/resources/db/changelog/db.changelog-messaging.yaml) |
| `sms_messages` | Patient/phone and reminder appointment/start snapshots, kind/body/dedupe/status/attempt/error/provider ID and timestamps; database outbox, not confirmed-delivery ledger | [SMS](../src/main/resources/db/changelog/db.changelog-sms.yaml), [reminder lifecycle](../src/main/resources/db/changelog/db.changelog-reminder-lifecycle.yaml) |
| `bills` | Patient, optional facility, issuer, description/date, santim amount/currency/status and receipt | [billing](../src/main/resources/db/changelog/db.changelog-billing.yaml) |
| `payments` | Bill/account, unique gateway reference, santim/currency, checkout/state/check/review/refund metadata | [billing](../src/main/resources/db/changelog/db.changelog-billing.yaml), [payment integrity](../src/main/resources/db/changelog/db.changelog-payment-integrity.yaml) |
| `payment_events` | Payment, event/detail/logical actor/time; append-only PostgreSQL history | [payment integrity](../src/main/resources/db/changelog/db.changelog-payment-integrity.yaml) |
| `access_events` | Logical account/patient/resource IDs, actor role, action/outcome/IP/time; immutable history independent of live entity deletion | [access audit](../src/main/resources/db/changelog/db.changelog-access-audit.yaml) |

### Cross-cutting invariants and indexes

- UUID primary identities; monetary values are integer santim; presentation uses
  ETB and Addis Ababa dates. Most event columns are timestamps with time zone;
  availability windows and date-only clinical values have different semantics.
- Patient account/Fayda uniqueness and provider-account linkage coexist with
  nullable legacy/unlinked records. A phone is not globally unique identity.
- Source records are unique by `(source_facility_id, external_id)` in applicable
  tables; patient identifiers by `(facility_id, identifier_system, identifier_value)`.
- Care grants/memberships/assignments have composite uniqueness. They represent
  separate permissions, not interchangeable ownership.
- Organization members are unique by `(organization_id, account_id)`.
  Organization/facility/member lookup indexes support administrative isolation.
- Scheduling queries and lock-based overlap checks use provider and interval
  indexes; manual flags use provider/review-state indexes. No blanket claim of a
  PostgreSQL exclusion constraint or refill pending uniqueness is made.
- SMS dedupe keys are unique, with patient/status and reminder appointment/start
  indexes; reminder keys distinguish scheduled start times.
- Source-version uniqueness and facility-row locking serialize imports. Atomic bundles
  commit chart rows, latest versions and successful journal completion together.
  Batches commit each accepted entry and progress count together; failures remain visible.
- ALLOWED access events share the audited database transaction; DENIED events are
  independently recorded after rollback. This does not roll back remote side effects.
- Payment references and receipts are unique. PostgreSQL permits at most one
  pending payment per bill via a partial unique index. Payment/access history
  has update/delete/truncate-blocking triggers.
- Patient, source, time and status indexes are defined across clinical/financial
  lists. Consult the linked changesets before adding duplicate indexes.

## 5. Current authorization matrix

Sources: [SecurityConfig](../src/main/java/com/MyChart/config/SecurityConfig.java),
[ClinicalAccess](../src/main/java/com/MyChart/services/ClinicalAccess.java),
[OrganizationAccess](../src/main/java/com/MyChart/organizations/OrganizationAccess.java)
and [FHIR security](../src/main/java/com/MyChart/connect/FhirSecurityConfig.java).
All entries remain subject to enabled account, current relationship, route,
resource and workflow checks. Organization administrators are providers/staff
with an active organization ADMIN membership, not a new global account role.

| Action | Patient/accepted proxy | Provider | Staff | Platform administrator | Organization administrator | Integration key |
|---|---|---|---|---|---|---|
| Read clinical record | Own/represented patient; results additionally released | Owned/shared patient | Exact active membership and assignment | No routine clinical access | No extra access from membership | Only supported facility-scoped exchange |
| Write native clinical entries | No | Current patient access | No | No | No extra access | Not native browser writes |
| Modify external clinical entries locally | No | Existing source guards deny applicable changes | No | No | No | Import updates only under authenticated source; version policy incomplete |
| Book/manage native appointments | Own/represented patient and linked provider | Own provider and patient relationship | Exact provider/patient assignment | No | No extra access | Not native browser routes |
| Dashboard/manual flags | No | Own provider and accessible patient | Managed provider and assigned patient | No | No extra access | No |
| Patient sharing/invitations | Patient sharing under existing service policy | Owning provider controls care-team invitations/grants | No | No | No extra access | No |
| Family grant/revoke | Strict patient owner | Owning provider | No | No | No extra access | No |
| SMS/language preference | `isPatientSelf` currently includes proxies; policy review needed | No | No | No | No extra access | No |
| Patient access-log read | Own/represented under existing self check | Owning provider | No | No routine clinical access | No extra access | No |
| Bill/void/refund recorded workflow | Own/represented bill reads, not clinic mutations | Patient access plus active ADMIN/BILLING membership in bill facility's active organization; independent bills issuer-only | Same bill-level policy plus assigned patient access | No routine clinical access | ADMIN/BILLING membership adds financial authority, never patient access | No external invoice route |
| Start patient payment | Own/represented patient, open bill and operational native billing facility (or independent bill) | No | No | No | No extra access | No payment-confirmation route |
| Patient messaging | Own/represented thread | Thread provider with active patient relationship | No | No | No extra access | No external Communication route |
| Provider availability/time off | Read/book-linked context, not modify | Own provider | Active provider membership | No routine schedule management | No extra access | Imported appointment subset only |
| Provider/organization onboarding | Apply/accept supported invitations | Apply/accept supported invitations | Accept supported invitations | Review applications/create organizations/manage facilities | Own organization members/contact | No |
| Integration keys/facility authority/history | No | No | No | Issue/revoke/configure and metadata history | No automatic integration administration | Own active key; operational organization/facility with an external workflow |
| Identity match link/unlink | No | No | No | Restricted metadata and administrative decision | No extra access | Import may propose matches; never decide |
| Organization membership/contact | No | Active own-org ADMIN or platform policy | Active own-org ADMIN or platform policy | Platform administration | Own active organization only | No |
| Task read/search/update | Patient-facing own/represented request API | Existing patient-facing care access | Existing patient-facing care access | No browser Task exchange | No extra access | Owning facility only |

This matrix does not claim department/purpose/resource-sensitive consent, institution-specific
merchant routing or settlement accounting. Facility-less native clinical/scheduling records do not
acquire facility ownership from these capabilities. Those remain explicit scope/release gates.

## 6. Proposed target additions (partially implemented)

Per-workflow authority, durable import-attempt metadata, latest source versions and admin freshness
are implemented. The broader diagram still includes unimplemented payload archives, automatic retry/
dead-letter processing, partner-profile validation and institution-acknowledged integration contracts.
See [the exact implemented import contract](CONNECTING.md#10-workflow-authority-and-reliable-imports).

```mermaid
flowchart LR
    Facility[Facility and organization]
    Capability[Explicit workflow capability and authoritative system]
    Connection[Authorized external-system connection]
    Event[Durable inbound event and source version]
    Process[Transactional mapping and profile validation]
    Conflict[Conflict, retry and dead-letter review]
    Record[Versioned source record and freshness]
    Outbox[Idempotent outbound event or request]
    Ack[Institution acknowledgement and reconciliation]
    Facility --> Capability
    Facility --> Connection --> Event --> Process --> Record
    Process --> Conflict
    Capability --> Process
    Capability --> Outbox --> Ack
```

Reuse existing facilities/organizations/identifiers/keys/requests instead of
creating every suggested logical entity as a new table. New persisted entities
need a demonstrated lifecycle, uniqueness, authority and retention requirement.
Do not assign a single organization owner to the global patient identity.

Preserve native/external provenance and explicit cross-institution care sharing.
Add institutional ownership/context to workflows that require it; do not replace
the existing care relationships wholesale. Keep external clinical modifications
in their authoritative EMR and route requests using the agreed contract.
