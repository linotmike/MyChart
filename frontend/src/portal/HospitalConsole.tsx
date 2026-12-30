import { useEffect, useState } from 'react';
import { ConsoleEmployee, ConsoleOverview, ConsolePatient, FrontDesk as Desk, Membership, consoleApi, frontDeskApi } from '../api';
import { EmptyCard, Loading, PageTitle, birr, dateOnly, errorText, shortDate, time } from './PatientPortal';
import { MyOrganization } from './Organizations';
import { HospitalSettingsPanel } from './HospitalSettings';
import { PatientPanel } from './FrontDesk';
import { Icon } from './icons';

// The hospital administrator's console: today's work, the staff and the registered patients of their hospital,
// with the organization settings in their own tab. Administrative figures only, never health records.

type Tab = 'overview' | 'employees' | 'patients' | 'settings';
const ROLE: Record<string, string> = { ADMIN: 'Administrator', FRONT_DESK: 'Front desk', BILLING: 'Billing', CLINICIAN: 'Clinician', PHARMACIST: 'Pharmacist' };
const ACTION: Record<string, string> = {
  SIGN_IN: 'Signed in', SIGN_OUT: 'Signed out', FRONT_DESK_PATIENT_REGISTER: 'Registered a patient',
  FRONT_DESK_PATIENT_LINK: 'Registered an existing MyChart patient', QUEUE_CHECK_IN: 'Checked a patient in', QUEUE_CALL: 'Called a patient in',
  QUEUE_DONE: 'Finished a visit', QUEUE_LEFT: 'Marked a patient as left', COUNTER_PAYMENT_RECORD: 'Took a payment at the counter',
  ORGANIZATION_STAFF_INVITE: 'Invited a staff member', ORGANIZATION_DOCTOR_INVITE: 'Invited a doctor', ORGANIZATION_DOCTOR_ADD: 'Added a doctor',
  ORGANIZATION_DOCTOR_REMOVE: 'Removed a doctor', ORGANIZATION_MEMBER_ADD: 'Added a member', ORGANIZATION_MEMBER_ROLE: 'Changed a role',
  ORGANIZATION_MEMBER_REMOVE: 'Removed a member',
};
const ago = (iso: string | null) => {
  if (!iso) return 'Never';
  const minutes = Math.round((Date.now() - new Date(iso).getTime()) / 60000);
  if (minutes < 60) return `${Math.max(1, minutes)} min ago`;
  if (minutes < 24 * 60) return `${Math.round(minutes / 60)} h ago`;
  return shortDate(iso);
};

export function HospitalConsole({ memberships, notify, me }: { memberships: Membership[]; notify: (text: string) => void; me: string }) {
  const administered = memberships.filter((m) => m.role === 'ADMIN' && m.organizationKind !== 'PHARMACY');
  const [organizationId, setOrganizationId] = useState(administered[0]?.organizationId ?? '');
  const [tab, setTab] = useState<Tab>('overview');
  const name = administered.find((m) => m.organizationId === organizationId)?.organizationName ?? '';
  if (administered.length === 0) return <MyOrganization memberships={memberships} notify={notify} me={me} />;
  return <div data-testid="hospital-console">
    <PageTitle back={false} title={name || 'Hospital'} icon="home" />
    {administered.length > 1 && <div className="form inline-form"><label htmlFor="console-org">Hospital</label>
      <select id="console-org" value={organizationId} onChange={(event) => setOrganizationId(event.target.value)}>
        {administered.map((m) => <option key={m.organizationId} value={m.organizationId}>{m.organizationName}</option>)}</select></div>}
    <div className="tabs" role="tablist">
      {([['overview', 'Overview'], ['employees', 'Employees'], ['patients', 'Patients'], ['settings', 'Settings']] as [Tab, string][])
        .map(([id, label]) => <button key={id} role="tab" aria-selected={tab === id} onClick={() => setTab(id)}>{label}</button>)}
    </div>
    {tab === 'overview' && <Overview key={organizationId} organizationId={organizationId} go={setTab} />}
    {tab === 'employees' && <Employees key={organizationId} organizationId={organizationId} />}
    {tab === 'patients' && <Patients key={organizationId} organizationId={organizationId} notify={notify} />}
    {tab === 'settings' && <SettingsTab key={organizationId} organizationId={organizationId}
      memberships={memberships.filter((m) => m.organizationId === organizationId)} notify={notify} me={me} />}
  </div>;
}

function Overview({ organizationId, go }: { organizationId: string; go: (tab: Tab) => void }) {
  const [data, setData] = useState<ConsoleOverview | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    const load = () => consoleApi.overview(organizationId, controller.signal).then(setData)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    void load();
    const timer = window.setInterval(() => void load(), 30000);
    return () => { controller.abort(); window.clearInterval(timer); };
  }, [organizationId]);
  if (!data) return error ? <div className="banner error" role="alert">{error}</div> : <Loading />;
  const q = data.queue;
  return <div className="console" data-testid="console-overview">
    <p className="muted">Today, {dateOnly(data.date)} · updates every 30 seconds</p>
    {data.alerts.length > 0 && <ul className="console-alerts">{data.alerts.map((a) =>
      <li key={a.text} className={`console-alert ${a.level}`} data-testid="console-alert">{a.text}</li>)}</ul>}

    <h2 className="console-heading">Patients today</h2>
    <div className="kpis">
      <Kpi label="Waiting" value={q.waiting} hint={q.longestWaitMinutes !== null ? `longest ${q.longestWaitMinutes} min` : undefined} testid="kpi-waiting" />
      <Kpi label="With a doctor" value={q.withDoctor} />
      <Kpi label="Seen" value={q.seen} testid="kpi-seen" />
      <Kpi label="Average wait" value={q.averageWaitMinutes !== null ? `${q.averageWaitMinutes} min` : '–'} />
      <Kpi label="Left without being seen" value={q.left} />
      <Kpi label="New registrations" value={data.patients.registeredToday} hint={`${data.patients.registeredThisWeek} this week · ${data.patients.total} in all`} />
    </div>

    <h2 className="console-heading">Money today</h2>
    <div className="kpis">
      <Kpi label="Collected" value={birr.format(data.money.total)} testid="kpi-collected" strong />
      <Kpi label="Cash" value={birr.format(data.money.cash)} />
      <Kpi label="Card" value={birr.format(data.money.card)} />
      <Kpi label="Online (Telebirr)" value={birr.format(data.money.online)} />
      <Kpi label="Unpaid bills" value={data.money.outstandingBills} hint={birr.format(data.money.outstanding)} />
    </div>

    <section className="card"><h2>Doctors today</h2>
      {data.doctors.length === 0 ? <p className="muted">No doctors yet. <button className="link" onClick={() => go('settings')}>Add doctors in Settings</button>.</p>
        : <div className="table-scroll"><table className="console-table">
          <thead><tr><th>Doctor</th><th>Seen</th><th>With them now</th><th>Waiting for them</th><th>Working hours</th></tr></thead>
          <tbody>{data.doctors.map((d) => <tr key={d.id} data-testid="console-doctor">
            <td>{d.name}</td><td>{d.seenToday}</td><td>{d.withNow}</td><td>{d.waitingForThem}</td>
            <td>{d.hasHours ? 'Set' : <span className="warn-text">Not set</span>}</td></tr>)}</tbody></table></div>}
    </section>

    <section className="card"><h2>Staff</h2>
      <p>{data.staff.doctors} doctors · {data.staff.frontDesk} front desk · {data.staff.billing} billing · {data.staff.administrators} administrators
        {data.staff.pendingInvitations ? ` · ${data.staff.pendingInvitations} invitations waiting` : ''}</p>
      <div className="actions"><button className="button" onClick={() => go('employees')}>See employees</button>
        <button className="button" onClick={() => go('patients')}>See patients</button></div>
    </section>
  </div>;
}

function Kpi({ label, value, hint, testid, strong }: { label: string; value: string | number; hint?: string; testid?: string; strong?: boolean }) {
  return <div className={`kpi${strong ? ' strong' : ''}`} data-testid={testid}>
    <span className="kpi-label">{label}</span><span className="kpi-value">{value}</span>{hint && <span className="muted">{hint}</span>}
  </div>;
}

function Employees({ organizationId }: { organizationId: string }) {
  const [list, setList] = useState<ConsoleEmployee[] | null>(null);
  const [filter, setFilter] = useState('all');
  const [open, setOpen] = useState<ConsoleEmployee | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    consoleApi.employees(organizationId, controller.signal).then(setList)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [organizationId]);
  if (!list) return error ? <div className="banner error" role="alert">{error}</div> : <Loading />;
  if (open) return <EmployeeDetail organizationId={organizationId} employee={open} back={() => setOpen(null)} />;
  const kind = (e: ConsoleEmployee) => e.doctor ? 'DOCTOR' : e.role;
  const shown = list.filter((e) => filter === 'all' || kind(e) === filter || (filter === 'ADMIN' && e.role === 'ADMIN'));
  const counts = (k: string) => list.filter((e) => kind(e) === k || (k === 'ADMIN' && e.role === 'ADMIN')).length;
  return <div data-testid="console-employees">
    <div className="filter-chips" role="group" aria-label="Show">
      {[['all', `Everyone (${list.length})`], ['DOCTOR', `Doctors (${counts('DOCTOR')})`], ['FRONT_DESK', `Front desk (${counts('FRONT_DESK')})`],
        ['BILLING', `Billing (${counts('BILLING')})`], ['ADMIN', `Administrators (${counts('ADMIN')})`]].map(([id, label]) =>
        <button key={id} className={`chip-button${filter === id ? ' on' : ''}`} aria-pressed={filter === id} onClick={() => setFilter(id)}>{label}</button>)}
    </div>
    <p className="muted">To invite, change roles or remove someone, use <strong>Settings</strong>.</p>
    {shown.length === 0 ? <EmptyCard icon="users" title="Nobody here" text="Nobody with this role yet." />
      : <section className="card list-card"><div className="table-scroll"><table className="console-table">
        <thead><tr><th>Name</th><th>Role</th><th>Works at</th><th>This week</th><th>Last sign-in</th></tr></thead>
        <tbody>{shown.map((e) => <tr key={e.memberId} data-testid="console-employee" className="clickable-row" onClick={() => setOpen(e)}>
          <td><button className="link" onClick={() => setOpen(e)}>{e.name ?? e.email}</button>{e.name && <span className="muted block">{e.email}</span>}
            {!e.enabled && <span className="warn-text block">Account disabled</span>}</td>
          <td>{e.doctor ? (e.role === 'ADMIN' ? 'Doctor · Administrator' : 'Doctor') : ROLE[e.role] ?? e.role}</td>
          <td>{e.facilities.length ? e.facilities.join(', ') : '–'}{e.hasHours === false && <span className="warn-text block">No working hours</span>}</td>
          <td>{week(e)}</td>
          <td>{ago(e.lastSignInAt)}</td>
        </tr>)}</tbody></table></div></section>}
  </div>;
}

const week = (e: ConsoleEmployee) => {
  const parts = [];
  if (e.doctor || e.thisWeek.seen) parts.push(`${e.thisWeek.seen} seen`);
  if (e.thisWeek.checkIns) parts.push(`${e.thisWeek.checkIns} check-ins`);
  if (e.thisWeek.payments) parts.push(`${e.thisWeek.payments} payments · ${birr.format(e.thisWeek.paymentsEtb)}`);
  return parts.length ? parts.join(' · ') : '–';
};

function EmployeeDetail({ organizationId, employee: e, back }: { organizationId: string; employee: ConsoleEmployee; back: () => void }) {
  const [activity, setActivity] = useState<{ at: string; action: string; outcome: string }[] | null>(null);
  useEffect(() => {
    const controller = new AbortController();
    consoleApi.activity(organizationId, e.memberId, controller.signal).then(setActivity).catch(() => setActivity([]));
    return () => controller.abort();
  }, [organizationId, e.memberId]);
  return <div data-testid="console-employee-detail">
    <button className="button small" onClick={back}><Icon name="back" size={16} />All employees</button>
    <section className="card"><h2>{e.name ?? e.email}</h2>
      <dl className="details">
        <div><dt>Role</dt><dd>{e.doctor ? (e.role === 'ADMIN' ? 'Doctor · Administrator' : 'Doctor') : ROLE[e.role] ?? e.role}</dd></div>
        <div><dt>Email</dt><dd>{e.email}</dd></div>
        {e.doctor && <div><dt>Works at</dt><dd>{e.facilities.join(', ') || '–'}</dd></div>}
        {e.doctor && <div><dt>Working hours</dt><dd>{e.hasHours ? 'Set' : 'Not set yet'}</dd></div>}
        <div><dt>Joined</dt><dd>{shortDate(e.addedAt)}</dd></div>
        <div><dt>Last sign-in</dt><dd>{e.lastSignInAt ? `${shortDate(e.lastSignInAt)} ${time(e.lastSignInAt)}` : 'Never'}</dd></div>
        <div><dt>This week</dt><dd>{week(e)}</dd></div>
        <div><dt>Account</dt><dd>{e.enabled ? 'Active' : 'Disabled'}</dd></div>
      </dl></section>
    <section className="card"><h2>Recent activity</h2>
      <p className="muted">Sign-ins and front desk work. Which patient records doctors open is shown only to the patients themselves.</p>
      {activity === null ? <Loading /> : activity.length === 0 ? <p className="muted">Nothing yet.</p>
        : <ul className="rows">{activity.map((a, i) => <li key={`${a.at}-${i}`} data-testid="employee-activity">
          <span><strong>{ACTION[a.action] ?? a.action}</strong><span className="muted">{shortDate(a.at)} {time(a.at)}{a.outcome === 'DENIED' ? ' · refused' : ''}</span></span></li>)}</ul>}
    </section>
  </div>;
}

function Patients({ organizationId, notify }: { organizationId: string; notify: (text: string) => void }) {
  const [query, setQuery] = useState('');
  const [submitted, setSubmitted] = useState('');
  const [list, setList] = useState<ConsolePatient[] | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const [desk, setDesk] = useState<Desk | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    setList(null);
    consoleApi.patients(organizationId, submitted, controller.signal).then(setList)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [organizationId, submitted, open]);
  useEffect(() => {
    const controller = new AbortController();
    frontDeskApi.desk(organizationId, controller.signal).then(setDesk).catch(() => undefined);
    return () => controller.abort();
  }, [organizationId]);
  if (open && desk) return <PatientPanel desk={desk} patientId={open} back={() => setOpen(null)} notify={notify} />;
  const owing = list?.filter((p) => p.outstandingEtb > 0).length ?? 0;
  return <div data-testid="console-patients">
    <form className="search" role="search" onSubmit={(event) => { event.preventDefault(); setSubmitted(query.trim()); }}>
      <Icon name="search" size={20} />
      <input aria-label="Search patients" placeholder="Name, phone, Fayda number or hospital number" maxLength={100}
        value={query} onChange={(event) => setQuery(event.target.value)} />
      <button className="button small">Search</button>
    </form>
    {error && <div className="banner error" role="alert">{error}</div>}
    {list === null ? (!error && <Loading />) : list.length === 0
      ? <EmptyCard icon="users" title={submitted ? 'No patients found' : 'No patients yet'} text="Patients appear here once the front desk registers them." />
      : <>
        <p className="muted">{list.length === 100 ? 'Showing the 100 most recent. Search to find others.' : `${list.length} patients`}
          {owing ? ` · ${owing} with unpaid bills` : ''}</p>
        <section className="card list-card"><div className="table-scroll"><table className="console-table">
          <thead><tr><th>Patient</th><th>Hospital no.</th><th>Phone</th><th>Visits</th><th>Last visit</th><th>Unpaid</th><th>MyChart</th></tr></thead>
          <tbody>{list.map((p) => <tr key={p.id} data-testid="console-patient" className="clickable-row" onClick={() => setOpen(p.id)}>
            <td><button className="link" onClick={() => setOpen(p.id)}>{p.name}</button><span className="muted block">Born {dateOnly(p.dateOfBirth)}</span></td>
            <td>{p.hospitalNumber ?? '–'}</td><td>{p.phoneNumber ?? '–'}</td><td>{p.visits}</td>
            <td>{p.lastVisitAt ? shortDate(p.lastVisitAt) : '–'}</td>
            <td>{p.outstandingEtb > 0 ? <span className="warn-text">{birr.format(p.outstandingEtb)}</span> : '–'}</td>
            <td>{p.hasMyChartAccount ? 'Yes' : 'Not yet'}</td></tr>)}</tbody></table></div></section>
      </>}
  </div>;
}

/** Settings: the hospital's own settings, and its staff, doctors and facilities. */
function SettingsTab({ organizationId, memberships, notify, me }: { organizationId: string; memberships: Membership[];
  notify: (text: string) => void; me: string }) {
  const [part, setPart] = useState<'hospital' | 'people'>('hospital');
  return <div>
    <div className="filter-chips" role="group" aria-label="Settings">
      <button className={`chip-button${part === 'hospital' ? ' on' : ''}`} aria-pressed={part === 'hospital'} onClick={() => setPart('hospital')}>
        Departments, prices and receipts</button>
      <button className={`chip-button${part === 'people' ? ' on' : ''}`} aria-pressed={part === 'people'} onClick={() => setPart('people')}>
        Staff, doctors and facilities</button>
    </div>
    {part === 'hospital' ? <HospitalSettingsPanel organizationId={organizationId} notify={notify} />
      : <MyOrganization memberships={memberships} notify={notify} me={me} />}
  </div>;
}
