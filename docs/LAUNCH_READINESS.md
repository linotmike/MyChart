# MyChart Ethiopia: launch assessment and prioritized backlog

Assessment date: **2026-12-22**. Baseline: `develop` at `9b34127`.

This is a code-grounded assessment against the commercial-launch brief supplied
by Birhanu. It is not a security certification, clinical approval, legal opinion,
or authorization to deploy with real patient information.

Implementation was initially paused for assessment, then resumed at the user's
request. The inventory below describes the assessed baseline; subsequent local
engineering progress is recorded separately below and does not imply production
approval.

## 1. Executive decision

The repository has a substantial, tested patient portal, native care workspace,
and an initial Connected mode. Do not rebuild those features.

**Commercial launch is blocked.** The main gaps are resource/workflow authority,
institutional clinical and financial permissions, reliable/version-aware
synchronization, verified patient identity policy, operational recovery evidence,
and approved partner/legal/clinical/security arrangements.

Recommend a **Connected-first controlled pilot**, with one or two consenting
institutions, one agreed FHIR contract, and synthetic data until all applicable
release gates are approved. Native, hybrid, laboratory, pharmacy, inpatient,
external-invoice/payment routing, and government integrations must be explicitly
included with evidence or excluded from that pilot.

Preserve the modular monolith, global patient identity, existing accounts, care
relationships, database history, and append-only logs. Organization membership
must not automatically grant clinical access. Cross-institution patient sharing
must remain possible through explicit, authorized relationships.

See [architecture, ERD and data dictionary](ARCHITECTURE.md),
[current connector contract](CONNECTING.md), and [operations runbook](RUNBOOK.md).

## 2. Evidence and status rules

Use these statuses independently of priority:

| Status | Required evidence |
|---|---|
| Not started | No implementation identified in the inspected baseline |
| In progress | Implementation or assessment exists, but acceptance is incomplete |
| Implemented | Code/schema/UI exists for the explicitly stated scope |
| Tests passing | Named automated checks passed for a recorded commit |
| Partner validated | Authorized institution verified its actual system/workflow |
| Approved for production | Responsible business, clinical, legal and technical owners signed applicable gates |
| Blocked by external requirements | Access, contract, policy, authority or independent review is missing |

Priorities are **P0** before the approved first pilot, **P1** broader commercial
deployment, and **P2** nationwide/advanced expansion. An optional feature becomes
P0 only when included in the agreed pilot scope.

Assessment method: inspect implementation, route inventory, schema, relevant
tests, deployment configuration and CI; distinguish code-level concerns from
reproduced failures. This was not an exhaustive vulnerability investigation or
load test. Repository-level security services outside the checked workflow were
not inspected. Unidentified functionality is not assumed to be impossible or
absent from every external system.

### Verified baseline

- PR [#38](https://github.com/linotmike/MyChart/pull/38) merged the reconciled
  dashboard/navigation at `c1e27f6`; its source tree is identical to merge
  `9b34127` (`64b012cde8369074a52819c0a262e5ce3ee8e29e`).
- [CI run 51177969216](https://github.com/linotmike/MyChart/actions/runs/51177969216)
  passed PostgreSQL backend verification, real-stack browser QA, frontend build,
  and the production-image build/unsafe-configuration rejection check.
- Local reconciliation validation: **36 focused backend tests**, **5 mocked-API
  Playwright scenarios**, frontend production build and whitespace checks passed.
  The five browser scenarios are not a replacement for the separate real-stack CI.
- No new live partner, real payment/refund, SMS-provider delivery, backup restore,
  independent security, clinical user-acceptance or legal approval evidence was
  obtained in this assessment.
- `npm audit --json` on 2026-12-22 reported **4 dependency advisories**:
  1 critical (`vite`), 2 high (`@playwright/test`, `playwright`), and
  1 moderate (`esbuild`). These packages are development/build/test tooling.
  This does not establish exploitability in the packaged production application.
  Triage, supported upgrades and a full regression run are required; do not apply
  an unreviewed `npm audit fix --force`.

### Subsequent local engineering progress (2026-12-22)

On `feature/foundation-reliability`; not partner validated:

- Added the safe environment template and strengthened production guards for
  test payment keys, logging-only SMS, separate migration credentials and all
  privileged MFA roles. Staging keeps its documented synthetic allowances.
- Updated Vite/Playwright and lockfile; `npm audit` now reports **zero**
  vulnerabilities. Frontend typecheck/production build passes; CI now runs audit.
- Restored and executed the paused regressions: they reproduced two stale-SMS
  failures and two refill concurrency failures before production-service changes.
- Implemented appointment/start-time reminder snapshots, dispatch eligibility
  checks, explicit cancellation/UI state and medication-first native refill
  locking. Added an additive migration and a legacy-data migration regression.
- Backend `verify` passed: **152 tests, 0 failures, 0 errors, 1 skipped**
  (151 executed). This local run used isolated **H2** databases, not PostgreSQL;
  the PostgreSQL-only append-only test was skipped. PostgreSQL concurrency and
  deployment-image verification remain outstanding.
- **Six** mocked-API browser scenarios passed, including cancelled reminder
  history, alongside existing clinic-navigation coverage.

This advances parts of L02/L03, not the remaining institutional authorization,
audit-consistency, integration, recovery or external release gates. Legacy
reminder upgrade limitations are documented in [release notes](RELEASE_NOTES.md).

### Institutional foundation implementation (2026-12-22)

Implemented on `feature/institutional-foundations`, based on `ede8474`;
not partner validated:

- **Audit:** required ALLOWED events share the audited database transaction.
  Failure injection proves clinical-write rollback when audit persistence fails.
  DENIED attempts remain independently recorded. Remote payment side effects are
  not made transactional by this database invariant.
- **Institutional finance:** active ADMIN/BILLING organization membership is layered
  on existing patient access for institutional bills/payment history/checks/voids/refunds.
  Independent bills remain original-issuer managed; patient/proxy access is retained.
  Revocation/suspension and membership-without-patient-access negatives are tested.
- **Capabilities:** explicit clinical/scheduling/refill/billing authority, preserving
  legacy defaults until overridden. External billing is rejected. Imported records
  remain read-only; patient request/checkout controls honor availability.
  Native records without a facility are not silently reassigned or tenant-gated.
- **Synchronization:** durable attempt/progress history, latest source versions,
  canonical idempotency, conservative timestamp/conflict enforcement and admin
  history/freshness. Tests cover concurrent identical imports, stale report dependencies,
  failed atomic imports, failed batch finalization and identity-link/unlink replay.
  This is not a raw-payload retry queue, automatic vendor connector or complete
  historical source-version archive.
- Added two application tables (now **42**), plus nullable capability columns.
  Historical source versions are not reconstructed; the first accepted replay seeds them.
- Full isolated-H2 backend `verify`: **161 tests, zero failures/errors, one skipped**
  (160 executed). The skipped append-only test requires PostgreSQL. **Eight**
  mocked-API browser scenarios pass; frontend typecheck/production build and `npm audit`
  pass with zero advisories. Initial admin-browser failure was a fixture using the
  wrong existing facility-detail endpoint; the corrected complete suite passes.

This advances L04/L05/L07's stated foundations, not partner/legal/clinical approval,
PostgreSQL upgrade/concurrency evidence, backup recovery, complete audit-event coverage,
automatic replay/backoff/dead-letter operations or national API access.

### Shared-device patient isolation (2026-12-26)

Resumed from merged PR #39 and fast-forwarded to `develop` at `dfa4fa2`, which
also includes subsequent front-desk, timeline, session-control and facility updates.
That development commit's CI passed; the baseline inventory below remains historical.

- Reproduced previous-patient medications remaining visible after a family-record
  switch while loading, after access denial and after a network failure.
- Scoped chart state to patient with per-attempt errors, hid abandoned charts/actions,
  ignored late responses and reset patient-specific page state.
- Added mocked-API browser regressions for delayed switching, rapid switch-back,
  denied/offline loads and successful retry. This advances L10's shared-device/error
  subset, not complete mobile, accessibility, partner or production acceptance.
- Validation: all **11** focused clinic/patient browser scenarios passed (including
  the three new regressions); app/test typechecks and frontend production build passed.
  Backend and full real-stack QA were not rerun for this frontend-only change.

### Database recovery and private staging preparation (2026-12-26)

- Added opt-in PostgreSQL drills for a clean install and a nonempty upgrade from
  the pre-reliability dashboard schema. They use the deployment role-setup SQL,
  real `pg_dump`/`pg_restore`, exact reconciliation of **46 public tables**,
  receipt-sequence continuity and a separately recovered MFA encryption key.
  Runtime DDL/trigger changes are denied; history remains append-only and duplicate
  pending payments remain prohibited before and after restore. Scratch databases
  and roles are removed automatically.
- Both recovery drills pass on an isolated loopback **PostgreSQL 16** server.
  Dump/restore/reconciliation measured approximately seven seconds in this tiny
  synthetic fixture; this is not a production recovery objective.
- Full backend `verify` passed: **177 reported tests, no failures/errors, two skipped**
  (the opt-in recovery drills were run separately and passed). Most service tests
  still explicitly use H2; this is not blanket PostgreSQL concurrency evidence.
- Full real-stack/mock browser QA passed: **79 scenarios**. The first run exposed
  same-patient refreshes closing open messages/results after the isolation fix;
  preserving same-patient page state corrected both existing regressions.
- A separate **HTTPS staging** journey passed through the actual Caddy browser gate
  and restricted PostgreSQL accounts: outsiders denied across all tested routes,
  both configured credentials accepted, privileged MFA enforced, mobile chart
  visibility, offline error/recovery and application logout verified.
- App/test typechecks, frontend production build and dependency audit pass, with
  zero npm advisories. The final private Compose model and Caddy configuration
  validate. CI now runs recovery and a fresh disposable gated HTTPS staging stack.
  A Docker daemon is unavailable locally; updated Docker/CI execution remains
  pending until the branch is submitted to CI.
- Added a [private DigitalOcean staging guide](STAGING.md), fail-closed two-credential
  gateway, internal Mailpit and explicit synthetic-only defaults. Corrected restore
  commands to use container credentials, fail on restore errors and restore runtime
  database grants. No droplet, DNS, existing site or real external integration changed.

This advances L09/L10's engineering verification and staging preparation. Public
certificate issuance, the existing-site cutover, encrypted off-server backup
recovery, approved RTO/RPO, comprehensive accessibility/load testing and external
partner/clinical/legal acceptance remain separate checks, not completed gates.

### Subsequent private Test Lab verification

- Private staging now provisions a native synthetic clinic once and offers an
  administrator-only Test Lab: generated encrypted role credentials, explicit
  audited reveal, and confirmed retire/recreate. Only tracked fixture accounts
  are disabled/signed out; clinical, financial and audit history remains.
  Founder administrators and unrelated clinics are preserved. Normal care,
  institutional billing and MFA permissions remain enforced.
- Two different founder administrators can bootstrap atomically on the same
  empty-database first start. The SSH helper creates private configuration,
  requires the exact clean reviewed commit, builds before container changes,
  checks public TLS/gate/readiness, creates readable backup archives, clears
  first-start secrets, and stops without deleting volumes.
- Full backend verification: **186 tests, zero failures/errors/skips**, including
  both PostgreSQL 16 recovery drills. Both drills restore/reconcile **47 tables**,
  including the new Test Lab state table. Tiny-fixture dump/restore took roughly
  10-11 seconds; this is not a production RTO.
- All **12 focused clinic/navigation/Test Lab browser tests** pass; frontend app
  and test typechecks and production build pass. Deployment-helper mocked safety
  tests pass (private prompts/configuration, exact password bounds, no overwrite,
  clean reviewed commit, build failure, outsider denial, bootstrap cleanup,
  readable archive and non-destructive stop). Workflow/Compose/migration YAML parses.
- The expanded **real gated HTTPS** journey passes against the packaged app,
  restricted PostgreSQL deployment roles, native Caddy and captured email:
  starter fixture, admin/doctor MFA, credential reveal, mobile layout, retirement,
  immediate old-session invalidation, new generation, patient/outage/logout.
  A bootstrap-free restart preserves the same generation, patient ID and account/
  patient counts on real PostgreSQL, and returns HTTPS readiness UP.
- Docker image/Compose execution on Linux and the actual droplet cutover remain
  pending; local native tests do not certify Docker, public certificate issuance,
  existing-site rollback, encrypted off-server recovery or production approval.
  See the [complete SSH and Test Lab guide](STAGING.md).

### Linux CI follow-up

The first PR #50 CI run exposed runner/startup issues not covered by native
Windows execution: default PostgreSQL clients added a `transaction_timeout`
setting unsupported by the PostgreSQL 16 recovery target, and curl exited on an
initial TLS broken pipe before Caddy finished starting. CI now selects the
PostgreSQL 16 client directory explicitly on Ubuntu 24.04 (installing the client
if missing), rather than relying on Ubuntu latest's changing bundled tools,
and retries startup transport/TLS
failures within a bounded readiness deadline. These changes do not suppress
restore errors or relax application/gateway assertions. Updated Linux execution
must pass before treating the staging release as verified.
The Test Lab browser regression also waits for the updated clinic UI before
asserting the captured request, rather than racing the asynchronous CSRF fetch.
The disposable Docker job binds HTTPS only to loopback port 18443 so a runner's
existing port-443 listener cannot collide with it; droplet ports are unchanged.
Session-expiry QA waits for the initial chart to finish loading and confirms
the setup logout succeeded before requesting a protected page, rather than
expiring a partially loaded chart with requests already in flight.

## 3. Assessed baseline inventory and missing features

References identify the implementation inspected at `9b34127`, not commercial approval.
For changes after that baseline, use the engineering progress above and the updated
[architecture/authorization matrix](ARCHITECTURE.md); baseline gaps below are not claims
that those subsequent implementations are absent.

| Area | Current scope/status | Missing or incomplete scope | Priority/evidence |
|---|---|---|---|
| Platform foundation | Java 21, Spring Boot, PostgreSQL/Liquibase, React/TypeScript, modular monolith; Tests passing | Full launch acceptance and domain-boundary documentation were missing | P0; [pom](../pom.xml), [CI](../.github/workflows/ci.yml) |
| Native/Connected/Hybrid authority | `MYCHART`/`EXTERNAL` facility flag and per-import source markers; Implemented | No per-capability authoritative-system configuration; Hybrid is not explicit | P0 if mixed workflows; otherwise exclude Hybrid; [Facility](../src/main/java/com/MyChart/models/Facility.java), [ConnectedRecords](../src/main/java/com/MyChart/connect/ConnectedRecords.java) |
| Organizations | Organization/facility grouping, scoped administrators, membership/contact management; Tests passing | Departments, branch-specific memberships, permission catalogue, operational/financial tenant context, institutional configuration history | P0 minimal isolation; P1 expanded admin; [OrganizationService](../src/main/java/com/MyChart/organizations/OrganizationService.java) |
| Clinical authorization | Global account roles plus owner/grant/staff/proxy checks; Tests passing | Institution/resource/purpose-sensitive policies; organization suspension does not itself revoke clinical relationships | P0 policy and negative tests; [ClinicalAccess](../src/main/java/com/MyChart/services/ClinicalAccess.java), [OrganizationAccess](../src/main/java/com/MyChart/organizations/OrganizationAccess.java) |
| Patient identity/MPI | UUID, optional Fayda/phone, facility identifiers, possible-match review, link/unlink and activation codes; Tests passing | Formal verification evidence, contact/address history, disputed identity handling, full merge dependency inventory and guardian verification | P0; [Patient](../src/main/java/com/MyChart/models/Patient.java), [IdentityReviewService](../src/main/java/com/MyChart/identity/IdentityReviewService.java) |
| Patients without contact identifiers | Native patient records need not have email, phone or Fayda; Implemented | Account creation/sign-in still uses email; no verified phone/no-contact account-access workflow | P0 policy for pilot population; P1 phone auth; [ActivationService](../src/main/java/com/MyChart/connect/ActivationService.java) |
| FHIR inbound | R4 Bundle transaction/batch, source IDs, facility keys, nine mapped resource types; Tests passing | Selected-profile validation, full HTTP/Bundle contract validation, external version/event ordering, durable inbound event/replay/conflict monitoring | P0; [FhirImportService](../src/main/java/com/MyChart/connect/FhirImportService.java), [FhirController](../src/main/java/com/MyChart/connect/FhirController.java) |
| FHIR outbound | Appointment/refill/cancellation requests as facility-scoped Tasks; Tests passing | Rescheduling, messages, invoice/payment/contact routing; partner-agreed acceptance versus fulfillment semantics and delivery/reconciliation evidence | P0 agreed request subset; P1 other routes; [FacilityRequestService](../src/main/java/com/MyChart/connect/FacilityRequestService.java) |
| Vendor connectors | Generic receiving FHIR endpoint; Implemented | No authorized vendor connector or actual institutional end-to-end validation demonstrated; no generic HL7 v2/webhook/batch adapter framework | P0 first authorized connector; P1/P2 other formats; [CONNECTING](CONNECTING.md) |
| Longitudinal patient record | Multiple source-tagged clinical lists, visits/results/medicines; Implemented | Unified timeline, synchronization freshness/completeness warnings, external source-system/version presentation; immunizations/procedures/referrals/documents | P0 source/freshness for pilot subset; P1 broader record; [PatientPortal](../frontend/src/portal/PatientPortal.tsx), [ClinicalEntry](../src/main/java/com/MyChart/models/ClinicalEntry.java) |
| Patient application | Account recovery, dashboard, appointments, results, meds, messages, bills, receipts, family access, security settings; Tests passing | Privacy requests, support workflow, phone identity, document access, explicit per-facility capability gating | P0 scope/error/pending clarity; P1 expansion; [PatientPortal](../frontend/src/portal/PatientPortal.tsx) |
| Doctor/staff workspace | Today/In Basket, scoped search/pagination, direct chart loading, doctor selection, manual review flags, schedules; Tests passing | Check-in/waiting queue, vitals, chief complaints, signed notes, treatment plans, lab orders, procedures, referrals, discharge workflows | P1 or explicit Native pilot scope; [ClinicPortal](../frontend/src/portal/ClinicPortal.tsx), [DoctorDashboardService](../src/main/java/com/MyChart/services/DoctorDashboardService.java) |
| Clinical amendments | Status changes/entered-in-error preserve rows; Implemented | Signed/finalized clinical note workflow and immutable revision history; imported updates overwrite mapped values | P0 imported correction policy; P1 Native expansion; [ClinicalRecordService](../src/main/java/com/MyChart/services/ClinicalRecordService.java) |
| Lab/diagnostic workflows | Component results, reference ranges, flags, finalization/release and external reports; Tests passing | Dedicated laboratory role/portal, orders/specimens, verification chain, report uploads, LIS connector, imaging workflow | P1; exclude unsupported workflows; [LabResultService](../src/main/java/com/MyChart/services/LabResultService.java), [LabResult](../src/main/java/com/MyChart/models/LabResult.java) |
| Pharmacy | Prescriptions and refill requests; Implemented | Pharmacist role/portal, fulfillment/partial dispensing, duplicate fulfillment protection, pharmacy catalog/reporting | P1; inventory/procurement P2; [ClinicalRecordService](../src/main/java/com/MyChart/services/ClinicalRecordService.java) |
| Native billing/payment integrity | Santim amounts, gateway verification, locked/reused checkouts, PostgreSQL pending-payment uniqueness, review/refund recording/history and reconciliation; Tests passing | Itemization, partial/cash payments, allocations, institutional reporting and verified live settlement/refund workflow | P0 live controls if payments in pilot; P1 expanded finance; [BillingService](../src/main/java/com/MyChart/services/BillingService.java) |
| Institutional/Connected finance | Optional bill facility; global gateway settings; In progress relative to launch brief | Per-institution merchant/config/access, authoritative external invoices/balances, acknowledged payment routing, contractual settlement model | P0 before institutional financial use; otherwise exclude; [BillingService](../src/main/java/com/MyChart/services/BillingService.java), [application](../src/main/resources/application.yml) |
| Authentication | Password recovery/lockout, cookie sessions, TOTP/recovery codes, production role requirements; Tests passing | Device/session catalogue, universal compromise/suspension logout policy, privileged recovery procedures, distributed throttling for scale | P0 suspension/recovery evidence; P1 distributed state; [TwoStepService](../src/main/java/com/MyChart/twostep/TwoStepService.java), [SecurityConfig](../src/main/java/com/MyChart/config/SecurityConfig.java) |
| Consent/family privacy | Explicit care grants, accepted/revoked family invitations, SMS preferences; Tests passing | Purpose/resource/institution-sensitive consent, active access expiry, verified guardianship, sensitive adolescent records, emergency access and privacy-request policies | P0 agreed pilot policy; P1 expansion; [PatientProxy](../src/main/java/com/MyChart/models/PatientProxy.java), [ClinicalAccess](../src/main/java/com/MyChart/services/ClinicalAccess.java) |
| Audit | Allowed/denied clinical access and immutable PostgreSQL access/payment history; Tests passing | Business-change/audit atomicity, organization/purpose/correlation fields, complete integration/admin event coverage and investigation/export procedures | P0 invariant and review; [AccessAuditAspect](../src/main/java/com/MyChart/audit/AccessAuditAspect.java), [AccessLogService](../src/main/java/com/MyChart/services/AccessLogService.java) |
| Medical documents | No dedicated secure document subsystem identified; Not started | Encrypted storage, authorization, type/size validation, scanning, short-lived downloads, audit, retention/recovery | P1, or P0 if documents included |
| Notifications | SMS database outbox with three attempts; content-free email after commit; Tests passing for existing cases | Dispatch-time consent/phone/visit checks, reschedule-aware reminder identity, durable email retries and provider-submission versus delivery status | P0; [SmsService](../src/main/java/com/MyChart/services/SmsService.java), [Notifier](../src/main/java/com/MyChart/services/Notifier.java) |
| Localization | English/Amharic patient UI, Ethiopian date/clock/currency/phone helpers; Tests passing for existing cases | Full clinic/admin localization, three-part names and geographic hierarchy, native clinical review | P0 reviewed pilot language subset; P1 expansion; [i18n](../frontend/src/i18n/), [Patient](../src/main/java/com/MyChart/models/Patient.java) |
| Mobile/low connectivity | Responsive UI, paginated patient search, request errors/session-expiry handling; Implemented | Installable PWA, explicit offline state, bounded retries/timeouts, accessibility/load evidence, controlled drafts/cache removal | P0 safe errors/shared-device/mobile pilot checks; P1 PWA; [api](../frontend/src/api.ts), [frontend](../frontend/) |
| Database/migrations | Additive Liquibase, source uniqueness, restricted deployment roles, history triggers; Tests passing | Upgrade-from-existing snapshot/restore proof, additional tenant consistency, full concurrency matrix and documented migration ownership | P0; [changelog](../src/main/resources/db/changelog/db.changelog-master.yaml), [database setup](../deploy/db-init/10-roles.sh) |
| Profiles/configuration | Local/prod/staging supported; staging permits synthetic sandbox/demo with production-like settings; Tests passing | Shared-development semantics need an explicit decision; tracked `deploy/.env.example` is missing and ignored by `.env.*` | P0 reproducible safe deployment; [ProductionReadiness](../src/main/java/com/MyChart/config/ProductionReadiness.java), [.gitignore](../.gitignore), [RUNBOOK](RUNBOOK.md) |
| Deployment/recovery | Docker/Caddy, readiness, nightly pg_dump and retention, manual recovery instructions; weekly automatic restore drill with row-count checks and timing; age encryption; rclone off-server copy; monitor service with email alerts (down, backup, drill, off-server copy, encryption, disk); CI proves backup, encryption, restore and decryption on every pull request; Implemented | Chosen and configured off-server storage, private-key custody (two places off the server), agreed recovery targets (RPO/RTO), a quarterly full restore on another machine, an outside uptime monitor, resource sizing evidence | P0; [compose](../deploy/docker-compose.yml), [backup](../deploy/backup.sh), [RUNBOOK](RUNBOOK.md) |
| CI/security/performance | Four CI jobs with real PostgreSQL/browser checks; Tests passing | Dependency/secret/static/container scans not present in checked workflow, ASVS assessment, independent penetration test, load/accessibility/restore jobs | P0 risk/restore/security evidence; P1 expanded automation; [CI](../.github/workflows/ci.yml) |
| Platform business/support | Provider and organization administrative onboarding; Implemented | Verified institution contracts/licenses, feature entitlements, customer support/escalation, usage/subscription tracking, brand clearance | P0 manual pilot operations/contracts; P1 automation; [OrganizationService](../src/main/java/com/MyChart/organizations/OrganizationService.java) |
| Government/national systems | Public Ministry guidance researched; Blocked by external requirements | Approved Ethiopian FHIR profiles/terminology and verified MFR endpoint/access/data terms; no confirmed national API integration | P2 unless required by first partner; do not fabricate access |
| Commercial/legal/clinical approval | No approval evidence supplied; Blocked by external requirements | All applicable contracts, legal/privacy/hosting/retention policies, clinical acceptance, training, independent assessment and formal go-live decision | P0; [release checklist](RELEASE_NOTES.md), [RUNBOOK](RUNBOOK.md) |

### Coverage of all 35 brief sections

| Brief section | Assessment coverage |
|---|---|
| 1. Mission and primary objective | Sections 1 and 5; Connected-first scope and retained institutional authority |
| 2. Review the existing application | Sections 2-4; baseline evidence, inventory and verified versus unverified findings |
| 3. Three healthcare facility operating modes | Authority inventory, section 5 and L05; Hybrid excluded unless explicitly scoped |
| 4. Enterprise organization and facility architecture | Organizations/authorization inventory; architecture and authority diagrams |
| 5. Master Patient Index | Identity inventory, migration plan and identity release gate |
| 6. MyChart Connect interoperability engine | Inbound/outbound/vendor inventory, L06-L08 and integration data flow |
| 7. Unified longitudinal patient record | Source/freshness inventory, L07 and L14 |
| 8. Complete the patient application | Patient inventory and L10; unsupported features excluded |
| 9. Complete the native clinical workspace | Doctor/staff inventory, authority matrix and L14 |
| 10. Hospital and clinic administration portal | Organizations/business inventory; institutional operations and L14 |
| 11. Laboratory and diagnostic portal | Lab inventory and L14; explicit pilot exclusion |
| 12. Pharmacy portal | Pharmacy inventory and L14; explicit pilot exclusion |
| 13. Enterprise billing and payment system | Native/Connected finance inventory, L04/L11/L15 and financial gate |
| 14. Authentication and identity security | Authentication inventory, L04 and account recovery gate |
| 15. Authorization and medical data protection | Current authorization matrix, L04/L05 and institutional gate |
| 16. Consent, family access, and privacy | Consent inventory, proxy concern, L01/L04 and identity/privacy gates |
| 17. Audit and clinical record integrity | Audit/amendment inventory, L04 and migration invariants |
| 18. Document and medical file management | Document inventory and L14; no unsupported upload capability enabled |
| 19. Notifications and communication | Notification inventory, reminder concern, L03/L11 |
| 20. Ethiopian localization | Localization inventory and L10/L13 |
| 21. Mobile and low-connectivity support | Connectivity inventory, L10/L15 and browser acceptance |
| 22. Backend architecture and code quality | Current modular-monolith diagram, incremental backlog and test plan |
| 23. Frontend architecture and user experience | Frontend inventory, capability/error gating and L10 |
| 24. PostgreSQL and Liquibase architecture | Complete table dictionary/ERDs, additive migration plan and L09 |
| 25. Environment management | Profiles/configuration inventory and L02 |
| 26. Deployment and infrastructure | Deployment/recovery inventory, architecture and L09 |
| 27. Monitoring and operational readiness | L09/L12/L13, recovery/monitoring/incident gates |
| 28. Automated testing and continuous integration | Recorded CI evidence, L12 and section 8 |
| 29. Ethiopian legal, healthcare, and commercial readiness | Sections 8-9 and L01/L13; qualified approval remains external |
| 30. External integration verification | Sections 5 and 9, L06/L08/L11; no fabricated access/results |
| 31. Platform business and customer management | Business/support inventory, L01/L13/L15 |
| 32. Implementation phases | P0/P1/P2 backlog with explicit prerequisites and first five PRs |
| 33. Mandatory go-live release gates | Section 8 living gates; excluded/unvalidated capabilities disabled |
| 34. Instructions for the development agent | Assessment deliverables, status vocabulary, migrations and reviewed incremental work |
| 35. Final commercial objective | Section 1 decision and section 5 authority; no production claim |

## 4. Baseline code-level concerns and verification targets

These are assessment findings at `9b34127`. The progress section records which
failures/invariants have since been reproduced and addressed; unresolved policy,
PostgreSQL and external acceptance work remains separately gated.

These are not reproduced exploit reports or newly fixed bugs.

1. **Reminder eligibility:** `SmsService.dispatch` sends stored queued messages
   without re-reading consent/current phone or appointment state. The reminder
   dedupe key contains appointment ID but not the scheduled time. Verify opt-out,
   phone change, cancellation, expired visits and repeated rescheduling before
   implementing a migration-backed solution.
2. **Refill concurrency:** `requestRefill` checks for an existing pending row;
   `decideRefill` reads the request/medication without a pessimistic lock or
   optimistic version. Verify simultaneous requests and competing decisions on
   real PostgreSQL, including one refill remaining, stopped medications and
   Connected mode. Sequential tests do not prove race safety.
3. **Source versions:** inbound mappings locate an existing source record and
   replace mapped fields. No external `meta.versionId`/`lastUpdated` ordering
   or immutable inbound-event store was identified. A late replay can therefore
   apply stale values; verify with a partner-agreed version contract.
4. **Clinical status interpretation:** importer fallbacks map missing/unknown
   status and some medication states to local active/completed categories.
   Validate exact semantics with clinicians/partner profiles; do not invent
   certainty from an incomplete external record.
5. **FHIR contract/Task semantics:** hand-written mapping is not profile
   validation. Confirm Bundle request/response and capability metadata against
   the selected version. `ACCEPTED` currently approves a refill, while
   `IN_PROGRESS` does not decide it. Agree what acknowledgement/fulfillment means
   with the institution before changing or promising this behavior.
6. **Institution boundary:** clinical visibility and `canBill` depend on patient
   care relationships, not organization membership. `BillingService.create`
   accepts an active facility without an institutional membership check.
   Define resource ownership and authorized cross-institution access, then test
   disallowed financial/administrative operations without breaking patient sharing.
7. **Audit consistency:** the audit aspect wraps the business transaction;
   `AccessLogService.record` commits separately afterward. Denied attempts survive
   rollback, but successful mutation and required audit persistence are not one
   atomic commit. Test audit-store failure and implement an explicit invariant.
8. **Proxy privacy:** `isPatientSelf` includes accepted family proxies; it also
   guards SMS preferences/language. Decide which actions require the strict
   patient owner versus a verified representative. Active proxy access currently
   has no separate grant-expiry check beyond acceptance/revocation.
9. **Documentation/configuration:** the runbook requires a template that is not
   tracked or present. Existing release notes and local progress files contain
   stale claims. This assessment supersedes them for launch planning, not for
   operational commands; review those commands before a drill.
   Production guards exist, but some unsafe settings are warnings rather than
   startup rejection: test payment credentials, empty required-MFA roles,
   `sms.provider=log` and shared migration/runtime database credentials. Establish
   explicit release checks for these; a successful startup alone is insufficient.

## 5. Proposed scope and authority contract

For each participating facility, agree a matrix before enabling capabilities:

| Resource/workflow | Authoritative owner | MyChart permitted behavior |
|---|---|---|
| Global patient identity | Verified MPI policy, with institution identifiers | Link only through approved identity workflow; preserve corrections/history |
| External clinical records | Originating EMR | Read authorized synchronized copy; route correction requests, do not edit origin data locally |
| External appointment/refill | Originating institution | Submit request, show pending/acknowledged/confirmed/rejected distinctly |
| Native clinical/scheduling module | MyChart, only when explicitly enabled | Authorize, validate, audit and preserve amendment history |
| External invoice/balance | Owning institution | Import/revalidate; payment only under agreed merchant and acknowledgement contract |
| Payment status | Verified payment gateway plus invoice settlement rules | No success from redirect, unverified callback or offline UI |
| Notification delivery | Provider delivery evidence | Distinguish queued/submitted/delivered/failed/cancelled |

Proposed minimal pilot: account access and approved identity linking; source-tagged
Patient/Encounter/Condition/AllergyIntolerance/MedicationRequest/DiagnosticReport;
authorized appointment/refill/cancellation Tasks; basic institution administration,
patient consent/access history, safe notifications and recovery.

Do not call that a complete EMR, complete medical history, national registry,
verified pharmacy fulfillment, or government-approved service. Payments and
Native scheduling are separate inclusion decisions, not implicit defaults.

## 6. Prioritized implementation backlog

Each item needs an owner, reviewer and measurable acceptance evidence before
starting. Dependencies are actual prerequisites, not an assumed serial schedule.

| ID | Priority/status | Work and acceptance outcome | Prerequisites |
|---|---|---|---|
| L01 | P0 / Blocked by external requirements | Agree pilot institution(s), feature exclusions, authoritative systems, data-sharing, identity/consent, merchant/clinical policies, RTO/RPO and synchronization targets | Responsible business/clinical/legal contacts |
| L02 | P0 / Implemented; local checks passing, branch CI pending | Safe template, stronger production guards and tooling upgrades completed; require current-branch CI before release | No partner access needed for initial work |
| L03 | P0 / Implemented for reminders/native refills; PostgreSQL evidence pending | Consent/phone/schedule rechecks and medication-first native locking pass H2/browser regressions; verify PostgreSQL races and agreed Connected behavior | L01 representative/notification policy; dedicated PostgreSQL |
| L04 | P0 / In progress; audit/finance foundations tested | Atomic audited DB writes and membership-plus-patient finance controls implemented; complete proxy-sensitive policy, integration/admin event inventory and PostgreSQL evidence | L01 policy; retain existing care access |
| L05 | P0 / Implemented for supported workflows; acceptance pending | Capability configuration, import/request/billing enforcement and UI controls tested; no implicit facility ownership for independent native records | L01 authority acceptance; L04 boundary design |
| L06 | P0 / Blocked by external requirements | Select partner FHIR profile/version/terminology; validate imported shapes/statuses, identifiers and capability/Task contract | Authorized partner specification |
| L07 | P0 / In progress; journal/version/replay core tested | Durable attempt/latest-version ledger, transactional mapping, safe source-side resubmission and admin conflict/freshness implemented; automatic backoff/dead-letter/payload replay not implemented | L06 contract; L05 authority; retention and retry policy |
| L08 | P0 / Blocked by external requirements | Test an actual authorized EMR end to end, including duplicate/out-of-order/correction/withdrawal, outages and request acknowledgement | L05-L07; partner sandbox/access |
| L09 | P0 / In progress; PostgreSQL clean/upgrade/restore drills passing | Exact synthetic restore, restricted roles, sequences and separate MFA-key recovery verified; encrypted off-server recovery and approved RTO/RPO remain outstanding | L02 configuration; approved scratch environment, never production |
| L10 | P0 / In progress; targeted browser/staging checks passing | Family isolation, existing mobile/session journeys and HTTPS/offline recovery tested; comprehensive accessibility/slow-network/load acceptance remains outstanding | Approved pilot feature/language scope |
| L11 | P0 / Blocked by external requirements | Verify approved live communication/payment/refund routes if enabled; distinguish submission from delivery/settlement | Provider accounts/contracts and L01 inclusion decisions |
| L12 | P0 / Not started | ASVS-oriented review, dependency/static/secret/container checks, independent security assessment, measured load and operational alerting | Stable pilot scope/build; qualified independent reviewer |
| L13 | P0 / Blocked by external requirements | Native-language/clinical UAT, training, support/incident rehearsals, all applicable release signatures | Applicable L01-L12 outcomes |
| L14 | P1 / Not started | Scoped institutional roles/departments, source-aware unified timeline, secure documents, expanded native clinical/lab/pharmacy modules | Agreed broader product scope |
| L15 | P1 / Not started | External invoices/payment acknowledgement, institutional merchants/reporting, more outbound routes/adapters, subscription/support automation and PWA | Partner/financial contracts and domain isolation |
| L16 | P2 / Blocked by external requirements | Authorized MFR/national integrations, more vendors/languages, advanced inventory/imaging/analytics and validated multi-instance scale | Approved access plus actual demand |

Recommended first five implementation PRs after discussing this assessment:

1. L02: reproducible safe configuration and dependency-risk correction.
2. L03: reminder lifecycle and refill-concurrency regressions/fixes.
3. L04: audit atomicity and explicit institution/privacy boundaries.
4. L05 plus the agreed L06 subset: capabilities and honest Connected-mode contract.
5. L09: measured migration/restore exercise and recovery automation.

Partner/legal/clinical work in L01/L06/L08/L11 runs in parallel; blocked external
work must not be replaced by fabricated successful integrations.

## 7. Additive database migration plan

No migration is implemented in this assessment.

1. Inventory existing ownership/source/identifier fields and production schema
   version; never rewrite deployed changesets. Preserve the global patient table.
2. Add only required capability/authority and institutional ownership references,
   initially nullable or with explicit legacy behavior. Do not infer ownership
   from a clinician's current memberships or silently change existing grants.
3. Add reminder schedule snapshots/cancellation state and necessary locking or
   uniqueness for refill concurrency only after tests identify the invariant.
4. Add external system/connection and event/version/reconciliation state only
   when existing `integration_clients`/source IDs cannot represent the agreed
   partner contract; encrypted credential management is separate from key hashes.
5. Add audit correlation/institution/purpose/revision records without weakening
   append-only triggers. Preserve denied-attempt logging independently.
6. Backfill in bounded batches with ambiguity reports, identity-link/undo checks,
   orphan/duplicate counts and before/after reconciliation.
7. Add/enforce constraints and indexes after validating the backfill. Exercise
   clean install and upgrades from a representative prior schema on PostgreSQL
   using migration-owner and runtime-app roles.
8. Record rollout/rollback limits: prefer fix-forward; restoration of a
   pre-upgrade backup loses subsequent writes and requires explicit approval.

Every migration PR must state affected tables, authority/visibility changes,
defaults, backfill rules, indexes, data checks, compatibility and restore plan.

## 8. Testing and release plan

### Engineering gates

- Reuse [existing CI](../.github/workflows/ci.yml); add focused cases before fixes.
- Unit/mapping tests plus real PostgreSQL API/concurrency/constraint tests.
- Negative owner/grant/staff/proxy/organization/facility/integration-key cases;
  test suspension/revocation after login and request creation.
- Clean and prior-schema Liquibase upgrades; verify source IDs, account/care links,
  identity link/unlink and append-only protection after migration/restore.
- FHIR profile validation, duplicate replay, stale/new versions, patient/record
  mismatch, rollback/batch errors, external corrections and terminal Task states.
- Record approved synchronization-lag, replay/recovery, load/latency, delivery,
  RTO and RPO thresholds in the pilot contract; assert those exact thresholds
  during validation. Do not substitute generic success checks or invented targets.
- Gateway amount/currency/reference/status, duplicate checkout/callback,
  reconciliation/refund and institutional ownership cases; synthetic sandbox first.
- Full-stack browser journeys for all included roles, accessible keyboard/forms,
  small Android viewport, network failure/retry, pending requests and logout.
- Dependency/secret/static/container review, controlled load and scratch restore
  drills. Record exact commands, commit, environment, failures and exclusions.

### Living launch gates

Do not advance a gate without evidence and an accountable approver.

| Gate | Current status | Required evidence / responsible owner |
|---|---|---|
| Approved institution and pilot scope | Blocked by external requirements | Contract, participating systems, explicit capability exclusions / business + institution |
| Legal/privacy/hosting/brand requirements | Blocked by external requirements | Qualified Ethiopian advice, applicable approvals/processing terms/retention and brand review / legal + business |
| Verified identity and representative policy | In progress | Approved verification, disputes, merge/undo, guardianship and no-contact access workflows / clinical + privacy |
| Institutional isolation and authority | In progress | Contextual permissions, negative tests and source-of-truth matrix / engineering + institution |
| Account/MFA/suspension/recovery | Tests passing (existing subset) | Production policy and compromise/offboarding/recovery drills / security + operator |
| Clinical provenance and synchronization | In progress | Version/correction/replay/outage tests and actual partner validation / integration + clinical |
| Appointment/refill workflows | Tests passing (existing subset) | Lifecycle/concurrency and institution-confirmation semantics / engineering + institution |
| Financial integrity and live settlement, if enabled | Tests passing (existing subset) | Scoped merchant model, authorized payment/refund and reconciliation / finance + provider |
| Notification policy/delivery | In progress | Dispatch eligibility, provider submission/delivery evidence and failure recovery / engineering + operator |
| Secure deployment and tested restoration | In progress | Configuration, restricted roles, encrypted off-server restore/key drill with measured targets / operator |
| Monitoring and incident response | In progress | Alerts, runbooks, named on-call/support and rehearsals / operator + business |
| Independent security and dependency risk | Not started (launch assessment) | Advisory resolution/triage, ASVS review and independent test / security |
| Clinical/language/mobile acceptance and training | Blocked by external requirements | Native reviewer and clinical UAT sign-off, accessibility/low-bandwidth evidence / institution |
| Formal go-live approval | Blocked by external requirements | All applicable gates signed; excluded modules disabled / responsible stakeholders |

No feature currently has **Partner validated** or **Approved for production**
evidence in this assessment. Existing automated-test success must not be relabeled
as either status.

## 9. External requirements and decisions

- First institution: actual EMR/version, API access, approved exchange method,
  identifier/verification policy, resource authority and synchronization semantics.
- Ministry: approved FHIR package/profiles/terminology and MFR contract/access if
  required. Public guidance does not establish integration authorization.
- Payments: authorized Chapa merchant/refund/settlement model; never assume one
  global merchant is suitable for independent institutions. Verify any promised
  telebirr/CBE Birr method, webhook and settlement capability with the provider.
- Notifications: authorized AfroMessage sender/account and SMTP domain/delivery
  checks, preference and escalation policy.
- Hosting/recovery: approved data locations, encrypted storage/replication,
  separate secrets/key backup and measured recovery targets.
- Legal/clinical/security: qualified reviewers, institutional agreements, retention
  and representative/sensitive-record policies, independent testing and go-live
  authority. Do not assert government approval, partnerships or trademark clearance.
  Have qualified advisers confirm applicability and implementing rules for
  Ethiopian Personal Data Protection Proclamation No. 1321/2024, controller/
  processor responsibilities, registrations, cross-border hosting, privacy
  notices/terms, breach obligations, professional credentials and brand clearance.

Open decisions for the next discussion: exact first-pilot features, partner and
technical contact, which institution owns each workflow, payments inclusion,
identity/guardian policy, target hosting/recovery, and named gate owners.
