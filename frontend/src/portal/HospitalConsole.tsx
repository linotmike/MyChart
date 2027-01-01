import { useEffect, useState } from 'react';
import { ConsoleEmployee, ConsoleOverview, ConsolePatient, ConsolePayments, ConsoleReport, FrontDesk as Desk, Membership, consoleApi,
  consoleMoneyApi, departmentLabel, frontDeskApi } from '../api';
import { EmptyCard, Loading, PageTitle, birr, dateOnly, errorText, shortDate, time, todayInAddis } from './PatientPortal';
import { MyOrganization } from './Organizations';
import { HospitalSettingsPanel } from './HospitalSettings';
import { PatientPanel } from './FrontDesk';
import { Icon } from './icons';
import { t } from '../i18n';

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
    <PageTitle back={false} title={name || t('Hospital')} icon="home" />
    {administered.length > 1 && <div className="form inline-form"><label htmlFor="console-org">{t('Hospital')}</label>
      <select id="console-org" value={organizationId} onChange={(event) => setOrganizationId(event.target.value)}>
        {administered.map((m) => <option key={m.organizationId} value={m.organizationId}>{m.organizationName}</option>)}</select></div>}
    <div className="tabs" role="tablist">
      {([['overview', 'Overview'], ['employees', 'Employees'], ['patients', 'Patients'], ['payments', 'Payments'], ['reports', 'Reports'],
        ['settings', 'Settings']] as [Tab, string][])
        .map(([id, label]) => <button key={id} role="tab" aria-selected={tab === id} onClick={() => setTab(id)}>{t(String(label))}</button>)}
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
    <p className="muted">{t('Today,')}{' '}{dateOnly(data.date)}{' · '}{t('updates every 30 seconds')}</p>
    {data.alerts.length > 0 && <ul className="console-alerts">{data.alerts.map((a) =>
      <li key={a.text} className={`console-alert ${a.level}`} data-testid="console-alert">{a.text}</li>)}</ul>}

    <h2 className="console-heading">{t('Patients today')}</h2>
    <div className="kpis">
      <Kpi label={t('Waiting')} value={q.waiting} hint={q.longestWaitMinutes !== null ? t('longest {0} min', { 0: String(q.longestWaitMinutes) }) : undefined} testid="kpi-waiting" />
      <Kpi label={t('With a doctor')} value={q.withDoctor} />
      <Kpi label={t('Seen')} value={q.seen} testid="kpi-seen" />
      <Kpi label={t('Average wait')} value={q.averageWaitMinutes !== null ? t('{0} min', { 0: q.averageWaitMinutes }) : '–'} />
      <Kpi label={t('Left without being seen')} value={q.left} />
      <Kpi label={t('New registrations')} value={data.patients.registeredToday} hint={t('{0} this week · {1} in all', { 0: String(data.patients.registeredThisWeek), 1: String(data.patients.total) })} />
    </div>

    <h2 className="console-heading">{t('Money today')}</h2>
    <div className="kpis">
      <Kpi label={t('Collected')} value={birr.format(data.money.total)} testid="kpi-collected" strong />
      <Kpi label={t('Cash')} value={birr.format(data.money.cash)} />
      <Kpi label={t('Card')} value={birr.format(data.money.card)} />
      <Kpi label={t('Online (Telebirr)')} value={birr.format(data.money.online)} />
      <Kpi label={t('Unpaid bills')} value={data.money.outstandingBills} hint={birr.format(data.money.outstanding)} />
    </div>

    <section className="card"><h2>{t('Doctors today')}</h2>
      {data.doctors.length === 0 ? <p className="muted">{t('No doctors yet.')}{' '}<button className="link" onClick={() => go('settings')}>{t('Add doctors in Settings')}</button>.</p>
        : <div className="table-scroll"><table className="console-table">
          <thead><tr><th>{t('Doctor')}</th><th>{t('Seen')}</th><th>{t('With them now')}</th><th>{t('Waiting for them')}</th><th>{t('Working hours')}</th></tr></thead>
          <tbody>{data.doctors.map((d) => <tr key={d.id} data-testid="console-doctor">
            <td>{d.name}</td><td>{d.seenToday}</td><td>{d.withNow}</td><td>{d.waitingForThem}</td>
            <td>{d.hasHours ? t('Set') : <span className="warn-text">{t('Not set')}</span>}</td></tr>)}</tbody></table></div>}
    </section>

    <section className="card"><h2>{t('Staff')}</h2>
      <p>{count(data.staff.doctors, 'doctor')} · {data.staff.frontDesk}{' '}{t('front desk')}{' · '}{data.staff.billing}{' '}{t('billing')}{' · '}{count(data.staff.administrators, 'administrator')}
        {data.staff.pendingInvitations ? ` · ${t('{0} waiting', { 0: String(count(data.staff.pendingInvitations, 'invitation')) })}` : ''}</p>
      <div className="actions"><button className="button" onClick={() => go('payments')}>{t('See payments')}</button>
        <button className="button" onClick={() => go('employees')}>{t('See employees')}</button>
        <button className="button" onClick={() => go('patients')}>{t('See patients')}</button></div>
    </section>
  </div>;
}

function Kpi({ label, value, hint, testid, strong }: { label: string; value: string | number; hint?: string; testid?: string; strong?: boolean }) {
  return <div className={`kpi${strong ? ' strong' : ''}`} data-testid={testid}>
    <span className="kpi-label">{t(String(label))}</span><span className="kpi-value">{value}</span>{hint && <span className="muted">{hint}</span>}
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
    <div className="filter-chips" role="group" aria-label={t('Show')}>
      {[['all', `Everyone (${list.length})`], ['DOCTOR', `Doctors (${counts('DOCTOR')})`], ['FRONT_DESK', `Front desk (${counts('FRONT_DESK')})`],
        ['BILLING', `Billing (${counts('BILLING')})`], ['ADMIN', `Administrators (${counts('ADMIN')})`]].map(([id, label]) =>
        <button key={id} className={`chip-button${filter === id ? ' on' : ''}`} aria-pressed={filter === id} onClick={() => setFilter(id)}>{t(String(label))}</button>)}
    </div>
    <p className="muted">{t('To invite, change roles or remove someone, use')}{' '}<strong>{t('Settings')}</strong>.</p>
    {shown.length === 0 ? <EmptyCard icon="users" title={t('Nobody here')} text={t('Nobody with this role yet.')} />
      : <section className="card list-card"><div className="table-scroll"><table className="console-table">
        <thead><tr><th>{t('Name')}</th><th>{t('Role')}</th><th>{t('Works at')}</th><th>{t('This week')}</th><th>{t('Last sign-in')}</th></tr></thead>
        <tbody>{shown.map((e) => <tr key={e.memberId} data-testid="console-employee" className="clickable-row" onClick={() => setOpen(e)}>
          <td><button className="link" onClick={() => setOpen(e)}>{e.name ?? e.email}</button>{e.name && <span className="muted block">{e.email}</span>}
            {!e.enabled && <span className="warn-text block">{t('Account disabled')}</span>}</td>
          <td>{e.doctor ? (e.role === 'ADMIN' ? t('Doctor · Administrator') : t('Doctor')) : ROLE[e.role] ?? e.role}</td>
          <td>{e.facilities.length ? e.facilities.join(', ') : '–'}{e.hasHours === false && <span className="warn-text block">{t('No working hours')}</span>}</td>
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
    <button className="button small" onClick={back}><Icon name="back" size={16} />{t('All employees')}</button>
    <section className="card"><h2>{e.name ?? e.email}</h2>
      <dl className="details">
        <div><dt>{t('Role')}</dt><dd>{e.doctor ? (e.role === 'ADMIN' ? t('Doctor · Administrator') : t('Doctor')) : ROLE[e.role] ?? e.role}</dd></div>
        <div><dt>{t('Email')}</dt><dd>{e.email}</dd></div>
        {e.doctor && <div><dt>{t('Works at')}</dt><dd>{e.facilities.join(', ') || '–'}</dd></div>}
        {e.doctor && <div><dt>{t('Working hours')}</dt><dd>{e.hasHours ? t('Set') : t('Not set yet')}</dd></div>}
        <div><dt>{t('Joined')}</dt><dd>{shortDate(e.addedAt)}</dd></div>
        <div><dt>{t('Last sign-in')}</dt><dd>{e.lastSignInAt ? `${shortDate(e.lastSignInAt)} ${time(e.lastSignInAt)}` : t('Never')}</dd></div>
        <div><dt>{t('This week')}</dt><dd>{week(e)}</dd></div>
        <div><dt>{t('Account')}</dt><dd>{e.enabled ? t('Active') : t('Disabled')}</dd></div>
      </dl></section>
    <section className="card"><h2>{t('Recent activity')}</h2>
      <p className="muted">{t('Sign-ins and front desk work. Which patient records doctors open is shown only to the patients themselves.')}</p>
      {activity === null ? <Loading /> : activity.length === 0 ? <p className="muted">{t('Nothing yet.')}</p>
        : <ul className="rows">{activity.map((a, i) => <li key={`${a.at}-${i}`} data-testid="employee-activity">
          <span><strong>{t(String(ACTION[a.action] ?? a.action))}</strong><span className="muted">{shortDate(a.at)} {time(a.at)}{a.outcome === 'DENIED' ? ` · ${t('refused')}` : ''}</span></span></li>)}</ul>}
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
      <input aria-label={t('Search patients')} placeholder={t('Name, phone, Fayda number or hospital number')} maxLength={100}
        value={query} onChange={(event) => setQuery(event.target.value)} />
      <button className="button small">{t('Search')}</button>
    </form>
    {error && <div className="banner error" role="alert">{error}</div>}
    {list === null ? (!error && <Loading />) : list.length === 0
      ? <EmptyCard icon="users" title={submitted ? t('No patients found') : t('No patients yet')} text={t('Patients appear here once the front desk registers them.')} />
      : <>
        <p className="muted">{list.length === 100 ? t('Showing the 100 most recent. Search to find others.') : t('{0} patients', { 0: String(list.length) })}
          {owing ? ` · ${t('{0} with unpaid bills', { 0: String(owing) })}` : ''}</p>
        <section className="card list-card"><div className="table-scroll"><table className="console-table">
          <thead><tr><th>{t('Patient')}</th><th>{t('Hospital no.')}</th><th>{t('Phone')}</th><th>{t('Visits')}</th><th>{t('Last visit')}</th><th>{t('Unpaid')}</th><th>{t('MyChart')}</th></tr></thead>
          <tbody>{list.map((p) => <tr key={p.id} data-testid="console-patient" className="clickable-row" onClick={() => setOpen(p.id)}>
            <td><button className="link" onClick={() => setOpen(p.id)}>{p.name}</button><span className="muted block">{t('Born')}{' '}{dateOnly(p.dateOfBirth)}</span></td>
            <td>{p.hospitalNumber ?? '–'}</td><td>{p.phoneNumber ?? '–'}</td><td>{p.visits}</td>
            <td>{p.lastVisitAt ? shortDate(p.lastVisitAt) : '–'}</td>
            <td>{p.outstandingEtb > 0 ? <span className="warn-text">{birr.format(p.outstandingEtb)}</span> : '–'}</td>
            <td>{p.hasMyChartAccount ? t('Yes') : t('Not yet')}</td></tr>)}</tbody></table></div></section>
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
    <div className="field"><label htmlFor={`${id}-period`}>{t('Period')}</label>
      <select id={`${id}-period`} value={preset} onChange={(event) => {
        const p = PRESETS.find((x) => x.id === event.target.value); if (p) onChange(p.range());
      }}>
        {PRESETS.map((p) => <option key={p.id} value={p.id}>{t(String(p.label))}</option>)}
        <option value="custom" disabled={preset !== 'custom'}>{t('Custom dates')}</option>
      </select></div>
    <div className="field"><label htmlFor={`${id}-from`}>{t('From')}</label>
      <input id={`${id}-from`} type="date" max={range.to} value={range.from} onChange={(event) => event.target.value && onChange({ ...range, from: event.target.value })} /></div>
    <div className="field"><label htmlFor={`${id}-to`}>{t('To')}</label>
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
      <div className="field"><label htmlFor="pay-method">{t('Paid by')}</label>
        <select id="pay-method" value={method} onChange={(event) => setMethod(event.target.value)}>
          <option value="">{t('Any way')}</option><option value="CASH">{t('Cash')}</option><option value="CARD">{t('Card')}</option><option value="ONLINE">{t('Online')}</option>
        </select></div>
      <div className="field"><label htmlFor="pay-staff">{t('Taken by')}</label>
        <select id="pay-staff" value={staff} onChange={(event) => setStaff(event.target.value)}>
          <option value="">{t('Everyone')}</option>
          {(data?.cashiers ?? []).map((c) => <option key={c.accountId} value={c.accountId}>{c.email}</option>)}
        </select></div>
      <a className="button" data-testid="payments-csv" href={consoleMoneyApi.paymentsCsvUrl(organizationId, { ...range, method, staff })} download>{t('Download for Excel')}</a>
    </div>
    {error && <div className="banner error" role="alert">{error}</div>}
    {!data ? (!error && <Loading />) : <>
      <p className="muted">{rangeLabel(range)} · {count(data.count, 'payment')}</p>
      <div className="kpis">
        <Kpi label={t('Collected')} value={money(data.totalEtb)} testid="pay-total" strong />
        <Kpi label={t('Cash')} value={money(data.cashEtb)} testid="pay-cash" />
        <Kpi label={t('Card')} value={money(data.cardEtb)} />
        <Kpi label={t('Online (Telebirr)')} value={money(data.onlineEtb)} />
        {data.refundedEtb > 0 && <Kpi label={t('Refunded')} value={money(data.refundedEtb)} hint={t('not in the total')} />}
      </div>

      {data.byStaff.length > 0 && <section className="card"><h2>{t('By cashier')}</h2><div className="table-scroll"><table className="console-table">
        <thead><tr><th>{t('Taken by')}</th><th className="num">{t('Payments')}</th><th className="num">{t('Cash')}</th><th className="num">{t('Card')}</th><th className="num">{t('Total')}</th></tr></thead>
        <tbody>{data.byStaff.map((s) => <tr key={s.accountId} data-testid="pay-by-staff">
          <td>{s.email}</td><td className="num">{s.payments}</td><td className="num">{money(s.cashEtb)}</td><td className="num">{money(s.cardEtb)}</td>
          <td className="num"><strong>{money(s.totalEtb)}</strong></td></tr>)}</tbody></table></div></section>}

      <section className="card"><h2>{t('End-of-day cash counts')}</h2>
        {data.closes.length === 0 ? <p className="muted">{t('No cashier has closed their cash')}{' '}{oneDay ? t('this day') : t('in this period')}{' '}{t('yet. Cashiers close from')}{' '}<strong>{t('Front desk → Payments today')}</strong>.</p>
          : <div className="table-scroll"><table className="console-table">
            <thead><tr><th>{t('Day')}</th><th>{t('Cashier')}</th><th className="num">{t('Expected')}</th><th className="num">{t('Counted')}</th><th>{t('Difference')}</th><th>{t('Note')}</th></tr></thead>
            <tbody>{data.closes.map((c) => <tr key={c.id} data-testid="cash-close-row">
              <td className="nowrap">{dateOnly(c.date)}<span className="muted block">{t('closed')}{' '}{time(c.closedAt)}</span></td><td>{c.cashier}</td>
              <td className="num">{money(c.expectedEtb)}<span className="muted block">{count(c.cashPayments, 'payment')}</span></td>
              <td className="num">{money(c.countedEtb)}</td>
              <td>{c.differenceEtb === 0 ? t('Matches') : <span className="warn-text">{signed(c.differenceEtb)}</span>}
                {c.cashPaymentsAfterClose > 0 && <span className="warn-text block">+{money(c.cashAfterCloseEtb)}{' '}{t('taken after closing')}</span>}</td>
              <td>{c.note ?? '–'}</td></tr>)}</tbody></table></div>}
      </section>

      {data.rows.length === 0 ? <EmptyCard icon="billing" title={t('No payments')} text={t('Nothing was paid in this period with these filters.')} />
        : <section className="card list-card"><div className="table-scroll"><table className="console-table">
          <thead><tr><th>{oneDay ? t('Time') : t('When')}</th><th>{t('Receipt')}</th><th>{t('Patient')}</th><th>{t('For')}</th><th className="num">{t('Amount')}</th><th>{t('Paid by')}</th><th>{t('Taken by')}</th></tr></thead>
          <tbody>{data.rows.map((r, i) => <tr key={`${r.receipt}-${i}`} data-testid="payment-row">
            <td className="nowrap">{oneDay ? time(r.at) : <>{shortDate(r.at)}<span className="muted block">{time(r.at)}</span></>}</td>
            <td className="nowrap">{r.receipt ?? '–'}</td><td>{r.patientName}</td>
            <td>{r.description}</td>
            <td className="num">{r.status === 'REFUNDED' ? <span className="struck">{money(r.amountEtb)}</span> : money(r.amountEtb)}
              {r.status === 'REFUNDED' && <span className="warn-text block">{t('Refunded')}</span>}</td>
            <td>{r.channel === 'ONLINE' ? t('Online · {0}', { 0: String(methodLabel(r.method)) }) : methodLabel(r.method)}{r.reference && <span className="muted block">{r.reference}</span>}</td>
            <td>{r.receivedBy}</td></tr>)}</tbody></table></div>
          {data.truncated && <p className="muted pad pad-bottom">{t('Showing the newest')}{' '}{data.rows.length}{t('. Choose a shorter period, or download for Excel, to see the rest.')}</p>}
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
  const totals = data?.totals;
  const busiest = data ? Math.max(...data.checkInsByHour) : 0;
  const peak = data && busiest > 0 ? data.checkInsByHour.indexOf(busiest) : -1;
  return <div data-testid="console-reports">
    <div className="toolbar">
      <RangePicker id="rep" range={range} onChange={setRange} />
      <a className="button" data-testid="report-csv" href={consoleMoneyApi.reportCsvUrl(organizationId, range.from, range.to)} download>{t('Download for Excel')}</a>
    </div>
    {error && <div className="banner error" role="alert">{error}</div>}
    {!data || !totals ? (!error && <Loading />) : <>
      <p className="muted">{rangeLabel(range)}</p>
      <div className="kpis">
        <Kpi label={t('Checked in')} value={totals.checkIns} testid="rep-checkins" />
        <Kpi label={t('Seen')} value={totals.seen} testid="rep-seen" />
        <Kpi label={t('Left without being seen')} value={totals.left} hint={totals.checkIns ? t('{0}% of check-ins', { 0: String(Math.round((totals.left / totals.checkIns) * 100)) }) : undefined} />
        <Kpi label={t('Average wait')} value={totals.averageWaitMinutes !== null ? t('{0} min', { 0: totals.averageWaitMinutes }) : '–'} />
        <Kpi label={t('New patients')} value={totals.newPatients} />
        <Kpi label={t('Billed')} value={money(totals.billedEtb)} />
        <Kpi label={t('Collected')} value={money(totals.collectedEtb)} testid="rep-collected" strong />
      </div>

      <section className="card"><h2>{t('Busiest hours')}</h2>
        {busiest === 0 ? <p className="muted">{t('No check-ins in this period.')}</p> : <>
          <p className="muted">{t('Check-ins by hour of the day (Addis Ababa time). Busiest:')}{' '}{String(peak).padStart(2, '0')}:00–{String(peak + 1).padStart(2, '0')}:00.</p>
          <div className="hours" role="img" aria-label={t('Check-ins by hour; busiest {0}:00', { 0: String(peak) })}>
            {data.checkInsByHour.map((n, h) => <span key={h} title={`${String(h).padStart(2, '0')}:00 · ${n}`} style={{ height: `${(n / busiest) * 100}%` }} />)}
          </div>
          <div className="hours-axis" aria-hidden="true">{data.checkInsByHour.map((_, h) => <span key={h}>{h % 3 === 0 ? h : ''}</span>)}</div>
        </>}
      </section>

      {data.departments.length > 0 && <section className="card"><h2>{t('By department')}</h2><div className="table-scroll"><table className="console-table">
        <thead><tr><th>{t('Department')}</th><th className="num">{t('Checked in')}</th><th className="num">{t('Seen')}</th><th className="num">{t('Left')}</th></tr></thead>
        <tbody>{data.departments.map((d) => <tr key={d.department} data-testid="rep-department">
          <td>{t(String(departmentLabel(d.department)))}</td><td className="num">{d.checkIns}</td><td className="num">{d.seen}</td><td className="num">{d.left}</td></tr>)}</tbody>
      </table></div></section>}

      <section className="card list-card"><h2 className="pad">{t('Day by day')}</h2><div className="table-scroll"><table className="console-table">
        <thead><tr><th>{t('Day')}</th><th className="num">{t('Checked in')}</th><th className="num">{t('Seen')}</th><th className="num">{t('Left')}</th><th className="num">{t('New patients')}</th>
          <th className="num">{t('Average wait')}</th><th className="num">{t('Billed')}</th><th className="num">{t('Collected')}</th></tr></thead>
        <tbody>{data.days.slice().reverse().map((d) => <tr key={d.date} data-testid="rep-day">
          <td>{dateOnly(d.date!)}</td><td className="num">{d.checkIns}</td><td className="num">{d.seen}</td><td className="num">{d.left}</td>
          <td className="num">{d.newPatients}</td><td className="num">{d.averageWaitMinutes !== null ? t('{0} min', { 0: String(d.averageWaitMinutes) }) : '–'}</td>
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
    <div className="filter-chips" role="group" aria-label={t('Settings')}>
      <button className={`chip-button${part === 'hospital' ? ' on' : ''}`} aria-pressed={part === 'hospital'} onClick={() => setPart('hospital')}>{t('Departments, prices and receipts')}</button>
      <button className={`chip-button${part === 'people' ? ' on' : ''}`} aria-pressed={part === 'people'} onClick={() => setPart('people')}>{t('Staff, doctors and facilities')}</button>
    </div>
    {part === 'hospital' ? <HospitalSettingsPanel organizationId={organizationId} notify={notify} />
      : <MyOrganization memberships={memberships} notify={notify} me={me} />}
  </div>;
}
