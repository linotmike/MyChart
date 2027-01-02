# MyChart Ethiopia release notes

## 1.1 (in progress)

- **Sign-in shared across servers.** Sessions are kept in the database (Spring Session JDBC, changeset 80) instead
  of one server's memory. Several MyChart servers can now run behind a load balancer: people stay signed in
  whichever server answers, and signing out, "sign out everywhere", a password reset, a closed or disabled account
  end their sessions on every server, including one still waiting for its two-step code. Sessions also survive a
  restart or upgrade. The cookie is still `JSESSIONID` with the same settings. **Deploying this signs everyone out
  once.** CI now runs the whole HTTPS staging test across two servers taking turns on every request.
  Two problems found and fixed on the way: the database session cookie would have been called `SESSION` without
  Secure, HttpOnly or SameSite (it is now set explicitly, with tests); and a request still running when someone
  signed in could write back the old session and sign them out again. Signing in (and finishing two-step sign-in)
  now starts a new session and deletes the old one instead of renaming it, so that can't happen; a test reproduces
  the case. A disabled account is now refused on every signed-in request, not only when a session exists.
- **Node.js 26 (long-term support until April 2029)** builds the web app in CI and in the production image; Node 22
  stops getting fixes at the end of April 2027. Dependabot now groups only minor and patch updates; each major
  upgrade comes as its own pull request, and Java and Node major versions are moved by hand.
- **Platform upgrade: Spring Boot 4.2** (Spring Framework 7.1, Spring Security 7, Hibernate 7, Jackson 3, Tomcat 11),
  from Spring Boot 3.5, whose free security fixes ended in June 2026. 4.2 gets free fixes until the end of 2027.
  Nothing changes for users: the JSON the web app receives keeps the same shape.
- **Invite patients to MyChart from the front desk.** A patient's page has **Invite to MyChart**: by text to their
  phone or by email. The patient opens the link, enters their email (the invited one, for an email), their date of
  birth and a password, and lands in their MyChart. The link works once, for 7 days; five wrong dates of birth end
  it; a new invitation replaces the old one; at most five a day per patient. Texted links go straight to the SMS
  provider and are never kept in the text history. The front desk sees when an invitation is waiting.
- **Receipts and queue tickets print on their own**, sized for a receipt printer: the receipt now shows the patient,
  their hospital number and what was paid for; the ticket shows the hospital, the time and "Please wait to be called".
- **Date of birth** at registration can't be today, in the future or before 1900.
- **Your data and privacy** (patient menu). Patients, and family with access, can **download their record**: a
  readable copy to print, and a data file (JSON) to move it elsewhere, with everything they can see in MyChart
  (conditions, allergies, medications, released results, visits, appointments, bills, payments, messages, care
  team, family access, texts and who viewed the record). Downloads are recorded in the access log. They can **ask
  for a correction**: it goes to the patient's primary doctor, who sees it in the In Basket, fixes the chart and
  answers ("Done" or "Not changed" with a reason); without a primary doctor, MyChart's administrators answer under
  **Patient requests**. The account holder can **ask to close their MyChart account**: an administrator closes it,
  which ends their sign-in everywhere; hospitals keep the medical records they made. Requests can be withdrawn while
  open; at most five can wait at once.
- **Amharic for staff screens.** The front desk, waiting room, doctors' screens, hospital console and settings,
  pharmacy and organization pages now have an **አማርኛ / English** switch in the header, like the patient portal.
  About 850 phrases were translated; durations, statuses, departments and roles follow the language too. Names,
  numbers and anything typed by people stay as entered; messages from the server (such as errors and the console's
  alerts) are still in English for now. The translations should be reviewed by a native Amharic speaker who works
  in an Ethiopian hospital before launch.
- **Amharic emails** for patients who chose Amharic: the same alerts they get by text (new bills, payments,
  results, messages, prescriptions, registrations, answers to their requests) now come by email in Amharic too.
- Fix: in the front desk's queue, each row's number, name and **Left** button now sit on one line.
- **Operations.** Backups are now **encrypted** (age) and can be **copied off the server** (rclone); a **restore
  drill** runs automatically every Sunday, restoring the night's dump into a scratch database and checking it, and
  records how long it took. A new **monitor** service emails alerts when MyChart stops answering, a backup, drill
  or off-server copy fails, backups aren't encrypted, or the disk is nearly full. CI now proves backup, encryption,
  restore and decryption on every pull request, scans for **secrets** (gitleaks), **vulnerable dependencies** (npm
  audit) and a **vulnerable production image** (Trivy), and runs GitHub's **CodeQL** code scanning. Dependabot
  proposes grouped dependency updates monthly.
- **Hospital settings.** Under **Hospital → Settings**, administrators now keep: the **departments** the hospital
  runs (check-in offers only those); **automatic hospital numbers** with their own prefix and next number (numbers
  typed by hand still work, and numbers already in use are skipped; two desks never get the same one); the
  **receipt header** (name, address, phone, TIN and a closing line) printed on every front desk receipt; **opening
  hours** for each day, shown at the front desk with whether the hospital is open now; and a **price list** the front
  desk picks from when it makes a bill. A bill copies the name and price, so changing the list never changes old
  bills. Staff, doctors and facilities moved to the second part of Settings. Changes are recorded in the access log.
- **Hospital console: payments, reports and the end-of-day cash count.** Two new tabs. **Payments** lists every
  payment in a period (today, yesterday, last 7 days, this month, last month or chosen dates), filtered by cash, card
  or online and by who took it, with totals, a by-cashier table, refunds shown apart, and each cashier's end-of-day
  cash count with any difference and their note. **Reports** shows, for a period, check-ins, patients seen, those who
  left without being seen, average wait, new patients, amounts billed and collected, the busiest hours of the day,
  each department, and a day-by-day table. Both download as a CSV file that opens in Excel (Amharic names included;
  cells that start with = are not run as formulas). At the front desk, **Payments today** has **Close my cash**: the
  cashier counts the drawer, MyChart shows the cash it expected from their payments, and a difference needs a note.
  Cash taken after closing is flagged to the administrator. Viewing and downloading are recorded in the access log.
- Fixes: queue numbers in the doctor's waiting room were squeezed into a thin bar; amounts in the console's tiles
  broke across two lines; "1 administrators"; the walk-in visit list now comes before the booking form.
- **Hospital console.** A hospital's administrators get a **Hospital** section (clinics and health groups keep the
  name *Organization*) with four tabs. **Overview** shows today at a glance and refreshes every 30 seconds: who's
  waiting, with a doctor, seen or left, the average and longest wait, new registrations, money collected by cash,
  card and online, unpaid bills, each doctor's patients today and whether their working hours are set, the staff,
  and alerts (long waits, doctors without hours, no front desk, invitations not yet accepted). **Employees** lists
  everyone with their role, where doctors work, this week's work (patients seen, check-ins, payments taken) and last
  sign-in, filtered by role; opening someone shows their sign-ins and desk work. Which records doctors open is never
  shown there: that stays in each patient's own access log. **Patients** lists the hospital's registered patients
  with hospital number, phone, visits, last visit, unpaid amount and whether they use MyChart, and opens the front
  desk patient page. **Settings** is the former organization page (facilities, doctors, members, invitations).
  The front desk patient page now also lists the patient's **walk-in visits**.
- **Walk-in queue.** Most patients walk in, so the front desk opens on **Queue today**. **Check in now** on any
  registered patient (straight after registering, too) takes a department, a doctor or *Any doctor*, and a reason,
  and gives the day's next **queue number** at that facility, with a printable ticket. The queue shows who's waiting,
  who's with a doctor, how long the longest wait is, and who was seen or left. Doctors who work there get a **Waiting
  room**: **Call next** (or **Call in**) takes the next patient who asked for them or for anyone, gives them the
  record and opens the chart; **Done** finishes the visit, and **Back to queue** returns them. Booked patients who
  arrive are checked in the same way, and their appointment is completed with the visit. The queue refreshes every
  20 seconds. The old Schedule tab at the desk is now **Appointments**.

- **Hospitals invite their own doctors.** On the Organization page, **Doctors → Invite a doctor** takes the
  doctor's name, email, the licence number the hospital checked, and where they work. The doctor gets an email,
  sets a password and starts working there straight away, with no review by the MyChart team: the hospital vouches
  for the licence, and MyChart records who vouched. A doctor who had already applied to MyChart accepts with the same
  email and password, and the hospital's invitation approves them. Doctors without a hospital still apply to MyChart
  directly. Doctors already in MyChart can still be added by email.

- **Hospitals add their own doctors.** A hospital's or clinic's **Administrator** has a **Doctors** card on the
  Organization page: add an approved MyChart doctor by email to one of its facilities, or remove one. The front desk
  can then book patients with them. Approving a doctor's licence stays with the MyChart team. Inviting the first
  member of an organization now defaults to Administrator, and the header shows an administrator's organization
  and role instead of "Front desk".

- **Pay for prescriptions in MyChart.** When a pharmacy accepts a prescription with a price, MyChart adds the
  pharmacy's bill. The patient can pay it online under **Billing**, or at the pharmacy. At hand-over, the pharmacy
  sees whether it's paid; if not, the pharmacist records cash or card and the patient gets a receipt. A prescription
  the patient has paid for can't be declined or cancelled by accident, and an unpaid one's bill is voided when it
  closes. Pharmacies that don't bill in MyChart keep "paid at the pharmacy".

- **A pharmacy is a store with its own login.** For a pharmacy, the roles are **Pharmacy manager** (the pharmacist in
  charge) and **Pharmacist**. The platform administrator invites the manager. The manager's login sees the
  pharmacy's prescriptions, can hand medicine over, and invites the store's pharmacists from its own Organization
  page. Hospitals no longer see the Pharmacist role, and pharmacies don't see hospital roles. Invitations no longer
  say "hospital".

- **Electronic prescriptions to pharmacies.** A pharmacy (a facility of type Pharmacy with its EFDA licence number on
  file) invites its staff as **Pharmacists**. Patients choose their pharmacy on **Medications**, and patients or their
  care team send an active medication there. Each prescription gets a unique serial number (`RX-YYYY-NNNNNN`).
  Pharmacies see a **Prescriptions** queue (New, Preparing, Ready, Done): accept with a price or decline with a
  reason, then mark it ready. The patient gets a 6-digit pickup code, and only a pharmacist hands medicine over, for
  that code. A repeat after the first dispensing uses one of the prescriber's refills. Patients are told at each
  step, and they can cancel or send a declined prescription elsewhere. Pharmacy staff see only the prescription and
  the patient's name and birth date, never the record; every step is in the patient's access log. Controlled
  medicines (narcotics and psychotropics) are refused for now and still need a paper prescription. Payment is at the
  pharmacy for now.

- **Staging Test Lab and easy SSH deployment.** Private staging automatically
  creates a synthetic native clinic with doctor, assigned staff, patient and
  front-desk logins. Administrators reveal generated encrypted credentials and
  retire/recreate the fixture without deleting history or changing founder
  accounts. Normal role permissions/MFA remain. Two founders can bootstrap
  separate administrators together. The deployment helper privately initializes
  configuration, builds a reviewed commit, checks gated HTTPS readiness, backs
  up the database, clears bootstrap secrets and stops without deleting volumes.
  See the [SSH commands and Test Lab guide](STAGING.md).
- **Private staging for two testers.** The staging Compose override protects all
  application/API/health paths with two configured Caddy browser credentials, in
  addition to MyChart login/MFA. Missing credentials fail configuration. It uses
  sandbox payments, internal captured email, disabled demo accounts/jobs and no
  published app/database ports. See the [DigitalOcean cutover guide](STAGING.md).
- **PostgreSQL recovery verification.** Opt-in clean-install and nonempty-upgrade
  drills use deployment roles, dump/restore all tables, preserve receipt sequences
  and separately recover the MFA key. Append-only history and restricted runtime
  permissions are checked after restore. CI also exercises fresh HTTPS staging.
  This is synthetic engineering evidence, not off-site recovery or production approval.
- **Family-record switching.** Switching patients immediately hides the previous chart and its actions.
  Failed or denied loads show an error instead of another patient's records; retry loads the selected
  patient's chart. Late responses from abandoned loads are ignored, and patient-specific page state resets.
  Same-patient refreshes preserve open conversations and results.

- **Hospital front desk.** A hospital's administrators invite staff by email (**Organization → Invite someone by
  email**); the link sets up a MyChart staff account. **Front desk** staff, who also act as cashier, get a **Front desk**
  page:
  - **Register patients** at the hospital, with its own hospital number (unique per hospital), phone and Fayda number.
    Fayda numbers and phone plus birth date are checked for duplicates. Someone already in MyChart is found only by
    their Fayda number **and** date of birth together, and is told they were registered.
  - **Book, see and cancel visits** with any doctor who works at the hospital, and see the day's schedule. A doctor
    booked for a patient they don't have yet gets the record.
  - **Bill and take payment at the counter, in cash or by card**, with a receipt number (the same numbering as
    online payments) and a print button. Only the full amount is taken; a bill the patient is paying online can't
    be paid twice.
  - **Close the day**: totals per person and method, with every receipt.
  Front desk staff never see health issues, medications, results, visit notes or messages; everything they do is
  in the patient's access log. Administrators can do front desk work too.
- **Security fix: a device that had just signed in was missed by "Sign out everywhere".** Sessions are now
  registered at sign-in.

- **Audit log for investigations.** The access log now also records sign-ins (including failed and locked ones),
  sign-outs, two-step codes and changes, password resets, devices signed out, and administrative changes:
  facilities, record systems, connection keys, organizations and their members, doctor approvals and duplicate
  decisions. Platform administrators search it (**Audit log**: dates, account, patient, event, outcome) and export
  the results as CSV; each search and export is logged too. Patients still see only events about their own record.
- **Where you're signed in.** Under sign-in security, patients and staff see every device they're signed in on
  (device, when signed in, last active, IP address), and can sign out any other device or all of them at once.
  A password reset signs the account out everywhere; turning two-step sign-in on or off signs out every other
  device; a disabled account is signed out on its next request (checked at most a minute apart,
  `mychart.sessions.recheck-seconds`). Sessions are held by the one application server, as before.
- **Timeline.** Patients (**Menu → Timeline**, or from Health Summary) and doctors (**Timeline** tab in the chart)
  see the whole record in date order: health issues, allergies, medications, test results, visits and
  appointments, from MyChart and from every connected facility, each marked with where it came from. Each facility
  that sends records is listed with when it last sent them, and the page says that care at unconnected facilities
  does not appear. Each kind of record keeps its own access check, audit entry and visibility rules.
- **Master Facility Register ID.** Each facility can record its ID in the Ministry of Health's Master
  Facility Register (**Facilities → Add a facility**, or on the facility's page), at most one facility per ID.
  The live register connection follows once API access is granted.
- **Test results as their own workflow.** A facility can send test results from its own laboratory system while
  everything else is charted in MyChart (**Facilities → Workflow authority → Test results**). Until set, results
  follow the clinical records setting, so existing facilities are unchanged.
- **Atomic database audit.** Required ALLOWED access events now commit with audited operations;
  audit-store failure rolls back clinical writes. Denials are independently recorded after rollback.
  Payment history/refund operations and facility-authority changes have explicit audit actions.
- **Institutional financial permissions.** Active organization Administrator/Billing membership
  is required in addition to existing patient access for institutional bills and their payment history,
  checks, voids and recorded refunds. Independent facility-less bills stay original-issuer managed.
  Patients/proxies retain their own bill access. The clinic explicitly selects an authorized institution.
- **Per-workflow authority.** Facilities can independently use Native/External/Disabled clinical,
  scheduling, refill and billing workflows. External billing remains unsupported. Existing defaults
  are preserved until overridden; patient controls reflect disabled external requests/checkouts.
  Disabling new billing does not stop reconciliation of existing payments.
- **Version-aware synchronization.** Durable import attempts, per-resource latest versions,
  canonical duplicate handling and conservative timestamp checks protect against stale overwrites.
  Facility administration shows attempt failures/partial completion and source freshness.
  Retry is source-side resubmission, not an automatic vendor connector or payload queue.
- **Institutional upgrade:** additive capability columns and two synchronization tables, with
  no destructive backfill or reassignment of existing patients/clinical records. Historical source
  versions cannot be reconstructed; the first post-upgrade delivery establishes the baseline.
  Back up before applying the migration; PostgreSQL upgrade/concurrency verification remains a release gate.
- **Foundation reliability.** Production now rejects test payment keys, logging-only SMS,
  shared/missing migration credentials and incomplete privileged MFA requirements.
  A tracked [environment template](../deploy/.env.example) makes required settings explicit.
  Staging retains synthetic-payment/SMS allowances with warnings.
- **Safe reminder lifecycle.** Queued texts recheck consent and phone number before each
  send. Reminders retain appointment/start-time snapshots; cancelled, rescheduled or
  started visits are cancelled in the outbox. Each new scheduled start can receive one
  reminder, and the patient UI distinguishes cancelled messages from messages still sending.
- **Concurrent native refills.** Medication-first database locks serialize requests,
  decisions and medication status changes. Competing requests/decisions return a conflict
  instead of creating duplicates or overwriting the first decision.
- **Frontend tooling.** Vite 6.4.6 and Playwright 1.66.1 replace the vulnerable versions;
  CI now audits npm dependencies. Browser installation must be rerun after upgrading.
- **Database upgrade:** the additive reminder migration adds nullable appointment snapshots
  and a lookup index. Legacy queued reminders are cancelled and replaced by fresh eligible
  reminders on the next scan. Sent/failed legacy reminders are conservatively associated
  with the current appointment time to avoid duplicate sends; their original schedule
  cannot be reconstructed. Back up before upgrading; schema rollback is not supplied.

- **Two-step sign-in.** After the password, a 6-digit code from an authenticator app (Google Authenticator,
  Microsoft Authenticator and similar). Required for doctors, staff and administrators in production; patients can
  turn it on under Personal Information. 10 one-time recovery codes for a lost phone. Wrong codes count towards
  the same 15-minute lock as wrong passwords, and each code works once. Secrets are encrypted at rest with
  `MYCHART_TWO_STEP_KEY`.
- **Connected mode.** A facility that keeps its own EMR (Tena Care, Orbit Health and others) sends its records to
  MyChart as FHIR R4 bundles, with a key an administrator issues under **Facilities**. Patients see those records
  next to everything else, marked with where they came from; in MyChart they are read-only. One record per person
  across facilities, matched by the EMR's own id or facility record number; Fayda matches are reviewed, not automatically linked. See
  [CONNECTING.md](CONNECTING.md).
- **Requests back to connected hospitals.** Patients ask a connected hospital for a refill of a medicine it
  prescribed, a new visit, or to cancel a visit it booked. The hospital's EMR collects these as FHIR Tasks and
  answers there; the patient sees the answer in MyChart.
- **Activation codes.** A doctor prints a code from the chart, or a connected EMR asks for one to print on the visit
  summary. The patient signs up with the code and their date of birth, without an email invitation.
- **Possible duplicates are reviewed, not linked automatically.** A connected facility's patient with a Fayda
  number or name and birth date already in MyChart becomes a separate record plus a review item for administrators
  (**Duplicates**). Linking moves the entries into one record and can be undone exactly.
- **Payments cannot be taken twice by accident.** Pressing Pay again offers the same open checkout. A checkout
  replaced after 30 minutes is still checked with Chapa for a week; if it was paid after the bill was settled, the
  payment is flagged for billing staff, who record the refund. Unsettled payments are checked in the background.
  Every payment event is kept in an append-only history.
- **Organizations.** A hospital group, clinic or other operator runs one or more facilities and has its own
  administrators. Platform administrators create organizations (**Organizations**) and choose which facilities each
  runs; every existing facility starts in an organization of its own. An organization's administrators (doctors or
  staff, under **Organization** in the clinic portal) add and remove members, set roles (Administrator, Clinician,
  Front desk, Billing) and keep their facilities' contact details current. They cannot see or change any other
  organization, and an organization always keeps at least one administrator. Membership does not open patient
  records: access still follows each patient's care team. Administrator and Billing memberships authorize
  institutional finance only when existing patient access also permits it.
- **Facilities screen for administrators:** add facilities, choose how each keeps its records, issue and revoke EMR
  keys, and list the MyChart doctors who work there.
- **Demo clinic for local development** (`MYCHART_DEMO_SEED=true`).

# 1.0.0

The first production release: a patient portal and clinic workspace for Ethiopia, connecting patients,
doctors, clinic staff and labs. Deploy with `deploy/` and [RUNBOOK.md](RUNBOOK.md).

## For patients

- **Sign in, recover and stay safe.**
  - Email and password sign-in. "Forgot your password?" sends a single-use reset link (30 minutes).
  - 5 wrong passwords lock the account for 15 minutes.
  - Sessions end after 15 minutes idle.
- **Home:** the next visit, a to-do list (new results, unread messages, bills, refills), the care team, and a link
  to the access log.
- **Messages:** secure conversations with the doctors on their care team. Email and text alerts never include
  the content.
- **Visits:** book, reschedule and cancel in Addis Ababa time, with arrival reminders.
- **Test results:**
  - released by the doctor, often with a note explaining them
  - high, low and abnormal values flagged
  - new results marked until opened
- **Medications:** current prescriptions. Refill requests, with the doctor's answer (approved, or the reason it
  wasn't).
- **Billing:**
  - pay by telebirr, CBE Birr, card or bank through Chapa
  - printable, sequentially numbered receipts
  - bills are marked paid only when Chapa confirms the exact amount
- **Health summary:** allergies, health issues and medications.
- **Text messages (opt-in):** a reminder the day before each visit, and short alerts. Never any health details.
  Patients see every text sent to them.
- **Family access:** a patient (or their primary doctor, for a child) can invite a parent, adult child or
  caregiver to act for them from their own account. Every action is logged under that person's name, and the
  patient can end access at any time.
- **Sharing:** patients choose which doctors can see their record.
- **Access log:** every view, change and blocked attempt on the record, which cannot be edited.
- **Amharic:** the whole patient portal in Amharic, with Ethiopian-calendar dates. Texts in Amharic use the
  Ethiopian date and clock, with the international time alongside.

## For doctors and clinic staff

- **Today:** the day's schedule, upcoming visits, and what's waiting in the In Basket.
- **In Basket:** refill requests to approve or deny (with a reason the patient sees), and patient messages.
- **Patients:** search by name or Fayda ID. Register patients with duplicate detection (Fayda ID and phone).
  Invite them to the portal.
- **Chart:**
  - overview and health record (allergies, coded health issues, prescriptions)
  - results: enter, flag, release with a note, finalize, or mark entered in error
  - visits, booking and billing
  - care team and sharing, and family access for the primary doctor
- **Schedule:** weekly hours and time off. **Staff:** invite nurses and front-desk staff, assign them to patients.
- Nothing clinical is ever deleted: mistakes are marked "entered in error" and kept in the history.

## For administrators and operators

- Doctor and clinic applications are reviewed by a platform administrator. Administrators cannot open patient
  records.
- A facility directory of hospitals, clinics, labs and pharmacies.
- **Production hardening:**
  - security headers (CSP, HSTS, frame denial, no referrer)
  - health probes
  - refuses to start with development settings (payment sandbox, plain http, no email)
- **One Docker image.** A compose stack with PostgreSQL, automatic HTTPS (Caddy) and nightly backups.
- [RUNBOOK.md](RUNBOOK.md): deployment, settings, upgrades, backup and restore drills, monitoring, incidents,
  security checklist and data protection.

## Quality

- **Backend:** integration tests for every feature on H2 and on PostgreSQL in CI. They cover permissions,
  auditing, payments (including forged webhooks and mismatched amounts), text messages and family access.
- **End to end:** 52 checks against the real backend, PostgreSQL, a mail catcher and a browser, on every pull
  request. They cover sign-in and recovery, every role's screens, payments through the test checkout, family
  access from the emailed link, and Amharic.
- **Production image:** CI builds the Docker image on every pull request and checks that it refuses to start with
  development settings.

## Before going live: checklist

These need a person, a contract or a real account. The software can't do them.

- [ ] **Hosting in Ethiopia.** Proclamation No. 1321/2024 requires personal data collected in Ethiopia to be
      stored in Ethiopia. Choose an Ethiopian data center for the server, the database and the backups. Confirm
      with a lawyer.
- [ ] **Legal:**
  - [ ] register as a data controller where required
  - [ ] publish a privacy notice and terms (family access, texts, payments, email)
  - [ ] sign processing agreements with the hosting, email, SMS and payment providers
- [ ] **Clinical governance:**
  - [ ] who may release results, and how fast
  - [ ] the policy for teenagers' confidential results under family access
  - [ ] message reply times and escalation (the portal says 2 business days and to call 907 in emergencies)
- [ ] **Chapa:** live keys, the webhook URL and secret. Make a small real payment and refund it.
- [ ] **AfroMessage:** check the adapter against the account (endpoint and fields). Get the sender name approved,
      then send a real reminder.
- [ ] **Email:** a sending domain with SPF, DKIM and DMARC, so invitations don't land in spam.
- [ ] **Amharic review:** a native speaker with clinical vocabulary reviews `frontend/src/i18n/am.ts` and the
      Amharic texts in `SmsService`.
- [ ] **Security:** an independent penetration test before real patient data, and a restore drill (RUNBOOK §5).
- [ ] **First administrator:** created with the bootstrap variables, which are then removed.

## Known limits

- **One app instance.** Sessions, the per-address sign-in limit and background jobs are in memory. Scaling out
  needs shared sessions (Spring Session JDBC) and jobs on one instance.
- **Clinic screens are English only.** Email is English only.
- **Lab staff:** lab results are entered by the ordering doctor. There's no lab-staff role, and no automatic
  import from lab machines (HL7/FHIR).
