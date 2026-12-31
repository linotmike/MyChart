import { useEffect, useState } from 'react';
import { ConsoleEmployee, ConsoleOverview, ConsolePatient, ConsolePayments, ConsoleReport, FrontDesk as Desk, Membership, consoleApi,
  consoleMoneyApi, departmentLabel, frontDeskApi } from '../api';
import { EmptyCard, Loading, PageTitle, birr, dateOnly, errorText, shortDate, time, todayInAddis } from './PatientPortal';
import { MyOrganization } from './Organizations';
import { HospitalSettingsPanel } from './HospitalSettings';
import { PatientPanel } from './FrontDesk';
import { Icon } from './icons';

// The hospital administrator's console: today's work, the staff and the registered patients of their hospital,
// with the organization settings in their own tab. Administrative figures only, never health records.

type Tab = 'overview' | 'employees' | 'patients' | 'payments' | 'reports' | 'settings';
const ROLE: Record<string, string> = { ADMIN: 'Administrator', FRONT_DESK: 'Front desk', BILLING: 'Billing', CLINICIAN: 'Clinician', PHARMACIST: 'Pharmacist' };
const ACTION: Record<string, string> = {
  SIGN_IN: 'Signed in', SIGN_OUT: 'Signed out', FRONT_DESK_PATIENT_REGISTER: 'Registered a patient',
  FRONT_DESK_PATIENT_LINK: 'Registered an existing MyChart patient', QUEUE_CHECK_IN: 'Checked a patient in', QUEUE_CALL: 'Called a patient in',
  QUEUE_DONE: 'Finished a visit', QUEUE_LEFT: 'Marked a patient as left', COUNTER_PAYMENT_RECORD: 'Took a payment at the counter',
  ORGANIZATION_STAFF_INVITE: 'Invited a staff member', ORGANIZATION_DOCTOR_INVITE: 'Invited a doctor', ORGANIZATION_DOCTOR_ADD: 'Added a doctor',
  ORGANIZATION_DOCTOR_REMOVE: 'Removed a doctor', ORGANIZATION_MEMBER_ADD: 'Added a member', ORGANIZATION_MEMBER_ROLE: 'Changed a role',
  ORGANIZATION_MEMBER_REMOVE: 'Removed a member',
};
const count = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`;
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
      {([['overview', 'Overview'], ['employees', 'Employees'], ['patients', 'Patients'], ['payments', 'Payments'], ['reports', 'Reports'],
        ['settings', 'Settings']] as [Tab, string][])
        .map(([id, label]) => <button key={id} role="tab" aria-selected={tab === id} onClick={() => setTab(id)}>{label}</button>)}
    </div>
    {tab === 'overview' && <Overview key={organizationId} organizationId={organizationId} go={setTab} />}
    {tab === 'employees' && <Employees key={organizationId} organizationId={organizationId} />}
    {tab === 'patients' && <Patients key={organizationId} organizationId={organizationId} notify={notify} />}
    {tab === 'payments' && <Payments key={organizationId} organizationId={organizationId} />}
    {tab === 'reports' && <Reports key={organizationId} organizationId={organizationId} />}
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
      <p>{count(data.staff.doctors, 'doctor')} · {data.staff.frontDesk} front desk · {data.staff.billing} billing
        · {count(data.staff.administrators, 'administrator')}
        {data.staff.pendingInvitations ? ` · ${count(data.staff.pendingInvitations, 'invitation')} waiting` : ''}</p>
      <div className="actions"><button className="button" onClick={() => go('payments')}>See payments</button>
        <button className="button" onClick={() => go('employees')}>See employees</button>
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

// ----- Periods -----
type Range = { from: string; to: string };
const shift = (iso: string, days: number) => {
  const d = new Date(`${iso}T12:00:00Z`); d.setUTCDate(d.getUTCDate() + days); return d.toISOString().slice(0, 10);
};
const PRESETS: { id: string; label: string; range: () => Range }[] = [
  { id: 'today', label: 'Today', range: () => ({ from: todayInAddis(), to: todayInAddis() }) },
  { id: 'yesterday', label: 'Yesterday', range: () => ({ from: shift(todayInAddis(), -1), to: shift(todayInAddis(), -1) }) },
  { id: 'week', label: 'Last 7 days', range: () => ({ from: shift(todayInAddis(), -6), to: todayInAddis() }) },
  { id: 'month', label: 'This month', range: () => ({ from: `${todayInAddis().slice(0, 7)}-01`, to: todayInAddis() }) },
  { id: 'lastMonth', label: 'Last month', range: () => {
    const first = `${todayInAddis().slice(0, 7)}-01`; const end = shift(first, -1); return { from: `${end.slice(0, 7)}-01`, to: end };
  } },
];
const presetOf = (r: Range) => PRESETS.find((p) => { const x = p.range(); return x.from === r.from && x.to === r.to; })?.id ?? 'custom';
const rangeLabel = (r: Range) => r.from === r.to ? dateOnly(r.from) : `${dateOnly(r.from)} – ${dateOnly(r.to)}`;

function RangePicker({ range, onChange, id }: { range: Range; onChange: (r: Range) => void; id: string }) {
  const preset = presetOf(range);
  return <>
    <div className="field"><label htmlFor={`${id}-period`}>Period</label>
      <select id={`${id}-period`} value={preset} onChange={(event) => {
        const p = PRESETS.find((x) => x.id === event.target.value); if (p) onChange(p.range());
      }}>
        {PRESETS.map((p) => <option key={p.id} value={p.id}>{p.label}</option>)}
        <option value="custom" disabled={preset !== 'custom'}>Custom dates</option>
      </select></div>
    <div className="field"><label htmlFor={`${id}-from`}>From</label>
      <input id={`${id}-from`} type="date" max={range.to} value={range.from} onChange={(event) => event.target.value && onChange({ ...range, from: event.target.value })} /></div>
    <div className="field"><label htmlFor={`${id}-to`}>To</label>
      <input id={`${id}-to`} type="date" min={range.from} max={todayInAddis()} value={range.to} onChange={(event) => event.target.value && onChange({ ...range, to: event.target.value })} /></div>
  </>;
}

const METHOD: Record<string, string> = { CASH: 'Cash', CARD: 'Card', TELEBIRR: 'Telebirr', CHAPA: 'Chapa', MOBILE_MONEY: 'Mobile money' };
const methodLabel = (m: string) => METHOD[m] ?? m.charAt(0) + m.slice(1).toLowerCase().replace(/_/g, ' ');
const money = (n: number) => birr.format(n);
const signed = (n: number) => n === 0 ? 'Matches' : n > 0 ? `${money(n)} over` : `${money(-n)} short`;

function Payments({ organizationId }: { organizationId: string }) {
  const [range, setRange] = useState<Range>(PRESETS[0]!.range());
  const [method, setMethod] = useState('');
  const [staff, setStaff] = useState('');
  const [data, setData] = useState<ConsolePayments | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    setData(null); setError('');
    consoleMoneyApi.payments(organizationId, { ...range, method, staff }, controller.signal).then(setData)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [organizationId, range, method, staff]);
  const oneDay = range.from === range.to;
  return <div data-testid="console-payments">
    <div className="toolbar">
      <RangePicker id="pay" range={range} onChange={setRange} />
      <div className="field"><label htmlFor="pay-method">Paid by</label>
        <select id="pay-method" value={method} onChange={(event) => setMethod(event.target.value)}>
          <option value="">Any way</option><option value="CASH">Cash</option><option value="CARD">Card</option><option value="ONLINE">Online</option>
        </select></div>
      <div className="field"><label htmlFor="pay-staff">Taken by</label>
        <select id="pay-staff" value={staff} onChange={(event) => setStaff(event.target.value)}>
          <option value="">Everyone</option>
          {(data?.cashiers ?? []).map((c) => <option key={c.accountId} value={c.accountId}>{c.email}</option>)}
        </select></div>
      <a className="button" data-testid="payments-csv" href={consoleMoneyApi.paymentsCsvUrl(organizationId, { ...range, method, staff })} download>
        Download for Excel</a>
    </div>
    {error && <div className="banner error" role="alert">{error}</div>}
    {!data ? (!error && <Loading />) : <>
      <p className="muted">{rangeLabel(range)} · {count(data.count, 'payment')}</p>
      <div className="kpis">
        <Kpi label="Collected" value={money(data.totalEtb)} testid="pay-total" strong />
        <Kpi label="Cash" value={money(data.cashEtb)} testid="pay-cash" />
        <Kpi label="Card" value={money(data.cardEtb)} />
        <Kpi label="Online (Telebirr)" value={money(data.onlineEtb)} />
        {data.refundedEtb > 0 && <Kpi label="Refunded" value={money(data.refundedEtb)} hint="not in the total" />}
      </div>

      {data.byStaff.length > 0 && <section className="card"><h2>By cashier</h2><div className="table-scroll"><table className="console-table">
        <thead><tr><th>Taken by</th><th className="num">Payments</th><th className="num">Cash</th><th className="num">Card</th><th className="num">Total</th></tr></thead>
        <tbody>{data.byStaff.map((s) => <tr key={s.accountId} data-testid="pay-by-staff">
          <td>{s.email}</td><td className="num">{s.payments}</td><td className="num">{money(s.cashEtb)}</td><td className="num">{money(s.cardEtb)}</td>
          <td className="num"><strong>{money(s.totalEtb)}</strong></td></tr>)}</tbody></table></div></section>}

      <section className="card"><h2>End-of-day cash counts</h2>
        {data.closes.length === 0 ? <p className="muted">No cashier has closed their cash {oneDay ? 'this day' : 'in this period'} yet.
          Cashiers close from <strong>Front desk → Payments today</strong>.</p>
          : <div className="table-scroll"><table className="console-table">
            <thead><tr><th>Day</th><th>Cashier</th><th className="num">Expected</th><th className="num">Counted</th><th>Difference</th><th>Note</th></tr></thead>
            <tbody>{data.closes.map((c) => <tr key={c.id} data-testid="cash-close-row">
              <td className="nowrap">{dateOnly(c.date)}<span className="muted block">closed {time(c.closedAt)}</span></td><td>{c.cashier}</td>
              <td className="num">{money(c.expectedEtb)}<span className="muted block">{count(c.cashPayments, 'payment')}</span></td>
              <td className="num">{money(c.countedEtb)}</td>
              <td>{c.differenceEtb === 0 ? 'Matches' : <span className="warn-text">{signed(c.differenceEtb)}</span>}
                {c.cashPaymentsAfterClose > 0 && <span className="warn-text block">+{money(c.cashAfterCloseEtb)} taken after closing</span>}</td>
              <td>{c.note ?? '–'}</td></tr>)}</tbody></table></div>}
      </section>

      {data.rows.length === 0 ? <EmptyCard icon="billing" title="No payments" text="Nothing was paid in this period with these filters." />
        : <section className="card list-card"><div className="table-scroll"><table className="console-table">
          <thead><tr><th>{oneDay ? 'Time' : 'When'}</th><th>Receipt</th><th>Patient</th><th>For</th><th className="num">Amount</th><th>Paid by</th><th>Taken by</th></tr></thead>
          <tbody>{data.rows.map((r, i) => <tr key={`${r.receipt}-${i}`} data-testid="payment-row">
            <td className="nowrap">{oneDay ? time(r.at) : <>{shortDate(r.at)}<span className="muted block">{time(r.at)}</span></>}</td>
            <td className="nowrap">{r.receipt ?? '–'}</td><td>{r.patientName}</td>
            <td>{r.description}</td>
            <td className="num">{r.status === 'REFUNDED' ? <span className="struck">{money(r.amountEtb)}</span> : money(r.amountEtb)}
              {r.status === 'REFUNDED' && <span className="warn-text block">Refunded</span>}</td>
            <td>{r.channel === 'ONLINE' ? `Online · ${methodLabel(r.method)}` : methodLabel(r.method)}{r.reference && <span className="muted block">{r.reference}</span>}</td>
            <td>{r.receivedBy}</td></tr>)}</tbody></table></div>
          {data.truncated && <p className="muted pad pad-bottom">Showing the newest {data.rows.length}. Choose a shorter period, or download for Excel, to see the rest.</p>}
        </section>}
    </>}
  </div>;
}

function Reports({ organizationId }: { organizationId: string }) {
  const [range, setRange] = useState<Range>(PRESETS[2]!.range());
  const [data, setData] = useState<ConsoleReport | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    setData(null); setError('');
    consoleMoneyApi.report(organizationId, range.from, range.to, controller.signal).then(setData)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [organizationId, range]);
  const t = data?.totals;
  const busiest = data ? Math.max(...data.checkInsByHour) : 0;
  const peak = data && busiest > 0 ? data.checkInsByHour.indexOf(busiest) : -1;
  return <div data-testid="console-reports">
    <div className="toolbar">
      <RangePicker id="rep" range={range} onChange={setRange} />
      <a className="button" data-testid="report-csv" href={consoleMoneyApi.reportCsvUrl(organizationId, range.from, range.to)} download>Download for Excel</a>
    </div>
    {error && <div className="banner error" role="alert">{error}</div>}
    {!data || !t ? (!error && <Loading />) : <>
      <p className="muted">{rangeLabel(range)}</p>
      <div className="kpis">
        <Kpi label="Checked in" value={t.checkIns} testid="rep-checkins" />
        <Kpi label="Seen" value={t.seen} testid="rep-seen" />
        <Kpi label="Left without being seen" value={t.left} hint={t.checkIns ? `${Math.round((t.left / t.checkIns) * 100)}% of check-ins` : undefined} />
        <Kpi label="Average wait" value={t.averageWaitMinutes !== null ? `${t.averageWaitMinutes} min` : '–'} />
        <Kpi label="New patients" value={t.newPatients} />
        <Kpi label="Billed" value={money(t.billedEtb)} />
        <Kpi label="Collected" value={money(t.collectedEtb)} testid="rep-collected" strong />
      </div>

      <section className="card"><h2>Busiest hours</h2>
        {busiest === 0 ? <p className="muted">No check-ins in this period.</p> : <>
          <p className="muted">Check-ins by hour of the day (Addis Ababa time). Busiest: {String(peak).padStart(2, '0')}:00–{String(peak + 1).padStart(2, '0')}:00.</p>
          <div className="hours" role="img" aria-label={`Check-ins by hour; busiest ${peak}:00`}>
            {data.checkInsByHour.map((n, h) => <span key={h} title={`${String(h).padStart(2, '0')}:00 · ${n}`} style={{ height: `${(n / busiest) * 100}%` }} />)}
          </div>
          <div className="hours-axis" aria-hidden="true">{data.checkInsByHour.map((_, h) => <span key={h}>{h % 3 === 0 ? h : ''}</span>)}</div>
        </>}
      </section>

      {data.departments.length > 0 && <section className="card"><h2>By department</h2><div className="table-scroll"><table className="console-table">
        <thead><tr><th>Department</th><th className="num">Checked in</th><th className="num">Seen</th><th className="num">Left</th></tr></thead>
        <tbody>{data.departments.map((d) => <tr key={d.department} data-testid="rep-department">
          <td>{departmentLabel(d.department)}</td><td className="num">{d.checkIns}</td><td className="num">{d.seen}</td><td className="num">{d.left}</td></tr>)}</tbody>
      </table></div></section>}

      <section className="card list-card"><h2 className="pad">Day by day</h2><div className="table-scroll"><table className="console-table">
        <thead><tr><th>Day</th><th className="num">Checked in</th><th className="num">Seen</th><th className="num">Left</th><th className="num">New patients</th>
          <th className="num">Average wait</th><th className="num">Billed</th><th className="num">Collected</th></tr></thead>
        <tbody>{data.days.slice().reverse().map((d) => <tr key={d.date} data-testid="rep-day">
          <td>{dateOnly(d.date!)}</td><td className="num">{d.checkIns}</td><td className="num">{d.seen}</td><td className="num">{d.left}</td>
          <td className="num">{d.newPatients}</td><td className="num">{d.averageWaitMinutes !== null ? `${d.averageWaitMinutes} min` : '–'}</td>
          <td className="num">{money(d.billedEtb)}</td><td className="num">{money(d.collectedEtb)}</td></tr>)}</tbody>
      </table></div></section>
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
