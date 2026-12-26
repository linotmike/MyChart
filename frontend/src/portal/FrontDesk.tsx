import { FormEvent, useEffect, useState } from 'react';
import {
  CounterPayment, DaySummary, DeskAppointment, DeskPatient, DeskPatientDetail, FrontDesk as Desk, Membership, Slot,
  careApi, frontDeskApi,
} from '../api';
import { Bill, portalApi } from './portalApi';
import { ConfirmButton, EmptyCard, Loading, PageTitle, birr, dateOnly, errorText, shortDate, time, todayInAddis } from './PatientPortal';
import { Icon } from './icons';

// The hospital front desk: registration, booking with the hospital's doctors, bills and payments at the counter.
// It shows no clinical information: health issues, medications, results and visit notes stay with the care team.

type Tab = 'patients' | 'schedule' | 'payments';
const STATUS: Record<DeskAppointment['status'], string> = {
  SCHEDULED: 'Scheduled', CANCELLED: 'Cancelled', COMPLETED: 'Completed', NO_SHOW: 'No-show',
};

export function FrontDesk({ memberships, notify }: { memberships: Membership[]; notify: (text: string) => void }) {
  const desks = memberships.filter((m) => m.role === 'FRONT_DESK' || m.role === 'ADMIN');
  const [organizationId, setOrganizationId] = useState(desks[0]?.organizationId ?? '');
  const [desk, setDesk] = useState<Desk | null>(null);
  const [tab, setTab] = useState<Tab>('patients');
  const [openPatient, setOpenPatient] = useState<string | null>(null);
  const [error, setError] = useState('');

  useEffect(() => {
    if (!organizationId) return;
    const controller = new AbortController();
    setDesk(null); setError(''); setOpenPatient(null);
    frontDeskApi.desk(organizationId, controller.signal).then(setDesk)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [organizationId]);

  if (desks.length === 0) return <EmptyCard icon="users" title="No front desk" text="You are not front desk staff at a hospital or clinic." />;
  const open = (id: string) => { setOpenPatient(id); setTab('patients'); window.scrollTo(0, 0); };

  return <div data-testid="front-desk">
    <PageTitle back={false} title="Front desk" icon="clipboard" />
    {desks.length > 1 && <div className="form inline-form"><label htmlFor="desk-org">Hospital or clinic</label>
      <select id="desk-org" value={organizationId} onChange={(event) => setOrganizationId(event.target.value)}>
        {desks.map((m) => <option key={m.organizationId} value={m.organizationId}>{m.organizationName}</option>)}</select></div>}
    {error && <div className="banner error" role="alert">{error}</div>}
    {!desk ? (!error && <Loading />) : <>
      <p className="muted">{desk.name} · You can see patients' details, visits here and bills. Health records stay with their care team.</p>
      <div className="tabs" role="tablist">
        {(['patients', 'schedule', 'payments'] as Tab[]).map((id) => <button key={id} role="tab" aria-selected={tab === id}
          onClick={() => { setTab(id); if (id !== 'patients') setOpenPatient(null); }}>
          {id === 'patients' ? 'Patients' : id === 'schedule' ? 'Schedule' : 'Payments today'}</button>)}
      </div>
      {tab === 'patients' && (openPatient
        ? <PatientPanel desk={desk} patientId={openPatient} back={() => setOpenPatient(null)} notify={notify} />
        : <Patients desk={desk} open={open} notify={notify} />)}
      {tab === 'schedule' && <Schedule desk={desk} open={open} />}
      {tab === 'payments' && <Payments desk={desk} />}
    </>}
  </div>;
}

function Patients({ desk, open, notify }: { desk: Desk; open: (id: string) => void; notify: (text: string) => void }) {
  const [query, setQuery] = useState('');
  const [submitted, setSubmitted] = useState('');
  const [results, setResults] = useState<DeskPatient[] | null>(null);
  const [mode, setMode] = useState<'search' | 'register' | 'link'>('search');
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    setResults(null); setError('');
    frontDeskApi.search(desk.organizationId, submitted, controller.signal).then(setResults)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [desk.organizationId, submitted]);

  if (mode === 'register') return <Register desk={desk} cancel={() => setMode('search')}
    done={(p) => { notify(`${p.givenName} ${p.familyName} registered.`); open(p.id); }} />;
  if (mode === 'link') return <LinkExisting desk={desk} cancel={() => setMode('search')}
    done={(p) => { notify(`${p.givenName} ${p.familyName} registered here.`); open(p.id); }} />;

  return <div>
    <div className="actions">
      <button className="button primary" onClick={() => setMode('register')}><Icon name="plus" size={18} />Register a new patient</button>
      <button className="button" onClick={() => setMode('link')}>Find an existing MyChart patient</button>
    </div>
    <form className="search" role="search" onSubmit={(event) => { event.preventDefault(); setSubmitted(query.trim()); }}>
      <Icon name="search" size={20} />
      <input aria-label="Search patients registered here" placeholder="Name, phone, Fayda number or hospital number"
        value={query} onChange={(event) => setQuery(event.target.value)} maxLength={100} />
      <button className="button small">Search</button>
    </form>
    {error && <div className="banner error" role="alert">{error}</div>}
    {results === null ? (!error && <Loading />) : results.length === 0
      ? <EmptyCard icon="users" title={submitted ? 'No patients found' : 'No patients registered yet'}
        text={submitted ? 'Check the spelling, or register them.' : 'Register the first patient, or find someone already in MyChart.'} />
      : <section className="card list-card"><ul className="rows clickable">{results.map((p) => <li key={p.id} data-testid="desk-patient">
        <button onClick={() => open(p.id)}><span><strong>{p.givenName} {p.familyName}</strong>
          <span className="muted">{p.hospitalNumber ? `${p.hospitalNumber} · ` : ''}Born {dateOnly(p.dateOfBirth)}
            {p.phoneNumber ? ` · ${p.phoneNumber}` : ''}{p.nationalIdLast4 ? ` · Fayda ••••${p.nationalIdLast4}` : ''}</span></span>
          <Icon name="chevron" /></button></li>)}</ul></section>}
  </div>;
}

function Register({ desk, cancel, done }: { desk: Desk; cancel: () => void; done: (p: DeskPatient) => void }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [duplicate, setDuplicate] = useState(false);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const f = new FormData(event.currentTarget);
    const value = (name: string) => String(f.get(name) ?? '').trim();
    setBusy(true); setError('');
    try {
      done(await frontDeskApi.register(desk.organizationId, {
        givenName: value('given'), familyName: value('family'), dateOfBirth: value('dob'),
        phoneNumber: value('phone') || undefined, nationalId: value('fayda') || undefined,
        hospitalNumber: value('number') || undefined, doctorId: value('doctor') || null,
        acknowledgePossibleDuplicate: f.get('different') === 'on',
      }));
    } catch (failure) {
      const text = errorText(failure);
      if (text.includes('confirm this is a different person')) setDuplicate(true);
      setError(text);
    } finally { setBusy(false); }
  }
  return <section className="card"><h2>Register a new patient</h2>
    <form className="form" onSubmit={(event) => void submit(event)}>
      <div className="two-col"><div><label htmlFor="fd-given">First name</label><input id="fd-given" name="given" required maxLength={100} disabled={busy} /></div>
        <div><label htmlFor="fd-family">Father's name</label><input id="fd-family" name="family" required maxLength={100} disabled={busy} /></div></div>
      <div className="two-col"><div><label htmlFor="fd-dob">Date of birth</label><input id="fd-dob" name="dob" type="date" max={todayInAddis()} required disabled={busy} /></div>
        <div><label htmlFor="fd-phone">Mobile phone</label><input id="fd-phone" name="phone" type="tel" maxLength={24} placeholder="09…" disabled={busy} /></div></div>
      <div className="two-col"><div><label htmlFor="fd-fayda">Fayda number (optional)</label><input id="fd-fayda" name="fayda" inputMode="numeric" maxLength={32} disabled={busy} /></div>
        <div><label htmlFor="fd-number">Hospital number (optional)</label><input id="fd-number" name="number" maxLength={40} pattern="[A-Za-z0-9/_\-]*" disabled={busy} /></div></div>
      <label htmlFor="fd-doctor">Primary doctor here (optional)</label>
      <select id="fd-doctor" name="doctor" disabled={busy} defaultValue=""><option value="">Not yet</option>
        {desk.doctors.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select>
      <p className="hint">The doctor gets the patient's record. If you leave this empty, the doctor they are booked with gets it.</p>
      {duplicate && <label className="check"><input type="checkbox" name="different" /> I checked: this is a different person</label>}
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions"><button className="button primary" disabled={busy}>Register</button>
        <button type="button" className="button" onClick={cancel}>Cancel</button></div>
    </form></section>;
}

function LinkExisting({ desk, cancel, done }: { desk: Desk; cancel: () => void; done: (p: DeskPatient) => void }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const f = new FormData(event.currentTarget);
    const value = (name: string) => String(f.get(name) ?? '').trim();
    setBusy(true); setError('');
    try { done(await frontDeskApi.link(desk.organizationId, value('fayda'), value('dob'), value('number'))); }
    catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }
  return <section className="card"><h2>Find an existing MyChart patient</h2>
    <p className="muted">Ask for their Fayda number and date of birth. Both must match. They are told they were registered here.</p>
    <form className="form" onSubmit={(event) => void submit(event)}>
      <div className="two-col"><div><label htmlFor="ln-fayda">Fayda number</label><input id="ln-fayda" name="fayda" inputMode="numeric" required maxLength={32} disabled={busy} /></div>
        <div><label htmlFor="ln-dob">Date of birth</label><input id="ln-dob" name="dob" type="date" max={todayInAddis()} required disabled={busy} /></div></div>
      <label htmlFor="ln-number">Hospital number (optional)</label><input id="ln-number" name="number" maxLength={40} pattern="[A-Za-z0-9/_\-]*" disabled={busy} />
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions"><button className="button primary" disabled={busy}>Find and register</button>
        <button type="button" className="button" onClick={cancel}>Cancel</button></div>
    </form></section>;
}

function PatientPanel({ desk, patientId, back, notify }: { desk: Desk; patientId: string; back: () => void; notify: (text: string) => void }) {
  const [detail, setDetail] = useState<DeskPatientDetail | null>(null);
  const [bills, setBills] = useState<Bill[]>([]);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [receipt, setReceipt] = useState<CounterPayment | null>(null);
  const refresh = () => setVersion((v) => v + 1);
  useEffect(() => {
    const controller = new AbortController(); const s = controller.signal;
    Promise.all([frontDeskApi.patient(desk.organizationId, patientId, s), portalApi.bills(patientId, s)])
      .then(([d, b]) => { setDetail(d); setBills(b); })
      .catch((failure: unknown) => { if (!s.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [desk.organizationId, patientId, version]);

  const run = async (work: () => Promise<unknown>, done: string) => {
    setBusy(true); setError('');
    try { await work(); notify(done); refresh(); return true; }
    catch (failure) { setError(errorText(failure)); return false; } finally { setBusy(false); }
  };

  if (!detail) return error ? <div className="banner error" role="alert">{error}</div> : <Loading />;
  const p = detail.patient;
  const upcoming = detail.appointments.filter((a) => a.status === 'SCHEDULED' && new Date(a.startsAt) > new Date());
  const past = detail.appointments.filter((a) => !upcoming.includes(a));
  return <div data-testid="desk-patient-panel">
    <button className="button small" onClick={back}><Icon name="back" size={16} />All patients</button>
    <section className="card"><h2>{p.givenName} {p.familyName}</h2>
      <dl className="details">
        <div><dt>Hospital number</dt><dd>{p.hospitalNumber ?? 'None'}</dd></div>
        <div><dt>Date of birth</dt><dd>{dateOnly(p.dateOfBirth)}</dd></div>
        <div><dt>Mobile phone</dt><dd>{p.phoneNumber ?? 'Not added'}</dd></div>
        <div><dt>Fayda number</dt><dd>{p.nationalIdLast4 ? `•••• •••• ${p.nationalIdLast4}` : 'Not added'}</dd></div>
        <div><dt>MyChart account</dt><dd>{p.hasMyChartAccount ? 'Yes' : 'Not yet'}</dd></div>
      </dl></section>
    {error && <div className="banner error" role="alert">{error}</div>}
    {receipt && <section className="card receipt-card" data-testid="counter-receipt" role="status">
      <h2>Payment received</h2>
      <p><strong>Receipt {receipt.receipt}</strong></p>
      <p>{birr.format(receipt.amountEtb)} · {receipt.method === 'CASH' ? 'Cash' : 'Card'}{receipt.reference ? ` · ${receipt.reference}` : ''}</p>
      <p className="muted">{shortDate(receipt.receivedAt)} {time(receipt.receivedAt)} · Received by {receipt.receivedBy}</p>
      <div className="actions"><button className="button" onClick={() => window.print()}>Print receipt</button>
        <button className="button" onClick={() => setReceipt(null)}>Done</button></div>
    </section>}

    <section className="card"><h2>Visits here</h2>
      {upcoming.length === 0 ? <p className="muted">No upcoming visits.</p>
        : <ul className="rows">{upcoming.map((a) => <li key={a.id} data-testid="desk-appointment">
          <span><strong>{shortDate(a.startsAt)} {time(a.startsAt)}</strong><span className="muted">{a.doctorName}</span></span>
          <span className="row-end"><ConfirmButton disabled={busy} label="Cancel" confirmLabel="Cancel visit"
            question={`Cancel the visit with ${a.doctorName}?`}
            onConfirm={() => void run(() => careApi.cancel(patientId, a.id), 'Visit cancelled.')} /></span></li>)}</ul>}
      <Book desk={desk} patientId={patientId} busy={busy} run={run} />
      {past.length > 0 && <details><summary>Earlier visits ({past.length})</summary>
        <ul className="rows">{past.map((a) => <li key={a.id}><span><strong>{shortDate(a.startsAt)}</strong>
          <span className="muted">{a.doctorName} · {STATUS[a.status]}</span></span></li>)}</ul></details>}
    </section>

    <Bills desk={desk} patientId={patientId} bills={bills} busy={busy} run={run} paid={setReceipt} setError={setError} />
  </div>;
}

function Book({ desk, patientId, busy, run }: {
  desk: Desk; patientId: string; busy: boolean; run: (work: () => Promise<unknown>, done: string) => Promise<boolean>;
}) {
  const [doctor, setDoctor] = useState(desk.doctors[0]?.id ?? '');
  const [date, setDate] = useState(todayInAddis());
  const [slots, setSlots] = useState<Slot[] | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    if (!doctor) return;
    const controller = new AbortController();
    setSlots(null); setError('');
    careApi.slots(doctor, date, controller.signal).then(setSlots)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [doctor, date, busy]);
  if (desk.doctors.length === 0) return <p className="muted">No doctors work here in MyChart yet, so visits can't be booked.</p>;
  const doctorName = desk.doctors.find((d) => d.id === doctor)?.name ?? 'the doctor';
  return <div className="form" data-testid="desk-book">
    <h3>Book a visit</h3>
    <div className="two-col"><div><label htmlFor="bk-doctor">Doctor</label>
      <select id="bk-doctor" value={doctor} onChange={(event) => setDoctor(event.target.value)}>
        {desk.doctors.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select></div>
      <div><label htmlFor="bk-date">Date</label><input id="bk-date" type="date" min={todayInAddis()} value={date}
        onChange={(event) => setDate(event.target.value)} /></div></div>
    {error && <p className="field-error" role="alert">{error}</p>}
    {slots === null ? (!error && <Loading />) : slots.length === 0 ? <p className="muted">No open times that day.</p>
      : <div className="slots">{slots.map((slot) => <button key={slot.startsAt} className="slot" disabled={busy}
        onClick={() => void run(() => careApi.book(patientId, doctor, slot.startsAt), `Booked with ${doctorName} at ${time(slot.startsAt)}.`)}>
        {time(slot.startsAt)}</button>)}</div>}
  </div>;
}

function Bills({ desk, patientId, bills, busy, run, paid, setError }: {
  desk: Desk; patientId: string; bills: Bill[]; busy: boolean;
  run: (work: () => Promise<unknown>, done: string) => Promise<boolean>; paid: (receipt: CounterPayment) => void;
  setError: (text: string) => void;
}) {
  const [paying, setPaying] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const due = bills.filter((b) => b.status === 'DUE');

  async function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const f = new FormData(event.currentTarget);
    const today = todayInAddis();
    if (await run(() => portalApi.createBill(patientId, {
      description: String(f.get('description') ?? '').trim(), amountEtb: String(f.get('amount') ?? ''),
      serviceDate: today, dueDate: today, facilityId: String(f.get('facility') ?? '') || null,
    }), 'Bill added.')) setAdding(false);
  }

  async function take(event: FormEvent<HTMLFormElement>, bill: Bill) {
    event.preventDefault();
    const f = new FormData(event.currentTarget);
    try {
      const receipt = await frontDeskApi.takePayment(patientId, bill.id, f.get('method') as 'CASH' | 'CARD',
        bill.amountEtb.toFixed(2), String(f.get('reference') ?? '').trim());
      setPaying(null); paid(receipt);
      await run(async () => undefined, `Paid. Receipt ${receipt.receipt}.`);
    } catch (failure) { setError(errorText(failure)); }
  }

  return <section className="card"><h2>Bills</h2>
    {bills.length === 0 ? <p className="muted">No bills here.</p>
      : <ul className="rows">{bills.map((b) => <li key={b.id} data-testid="desk-bill">
        {paying === b.id ? <form className="form grow" onSubmit={(event) => void take(event, b)}>
          <strong>{b.description} · {birr.format(b.amountEtb)}</strong>
          <fieldset className="choice"><legend>How did they pay?</legend>
            <label><input type="radio" name="method" value="CASH" defaultChecked /> Cash</label>
            <label><input type="radio" name="method" value="CARD" /> Card</label></fieldset>
          <label htmlFor={`ref-${b.id}`}>Card slip or reference (optional)</label>
          <input id={`ref-${b.id}`} name="reference" maxLength={100} disabled={busy} />
          <p className="hint">Take the full amount, {birr.format(b.amountEtb)}, before confirming.</p>
          <div className="actions"><button className="button primary" disabled={busy}>Confirm {birr.format(b.amountEtb)} received</button>
            <button type="button" className="button" onClick={() => setPaying(null)}>Cancel</button></div>
        </form> : <>
          <span><strong>{b.description}</strong><span className="muted">{birr.format(b.amountEtb)} · {b.facility}
            {b.status === 'PAID' ? ` · Paid, receipt ${b.receipt}` : b.status === 'VOID' ? ' · Voided' : b.pendingTxRef ? ' · Paying online now' : ' · Due'}</span></span>
          {b.status === 'DUE' && <span className="row-end"><button className="button small primary" disabled={busy || !!b.pendingTxRef}
            onClick={() => setPaying(b.id)}>Take payment</button></span>}
        </>}
      </li>)}</ul>}
    {due.length === 0 && !adding && bills.length > 0 && <p className="muted">Nothing due.</p>}
    {adding ? <form className="form" onSubmit={(event) => void create(event)}>
      <h3>New bill</h3>
      <label htmlFor="nb-desc">What it's for</label><input id="nb-desc" name="description" required maxLength={200} placeholder="e.g. Card and consultation" disabled={busy} />
      <div className="two-col"><div><label htmlFor="nb-amount">Amount (ETB)</label>
        <input id="nb-amount" name="amount" type="number" min="1" max="1000000" step="0.01" required disabled={busy} /></div>
        <div><label htmlFor="nb-facility">Facility</label><select id="nb-facility" name="facility" disabled={busy}>
          {desk.facilities.map((f) => <option key={f.id} value={f.id}>{f.name}</option>)}</select></div></div>
      <div className="actions"><button className="button primary" disabled={busy}>Add bill</button>
        <button type="button" className="button" onClick={() => setAdding(false)}>Cancel</button></div>
    </form> : <div className="actions"><button className="button" onClick={() => setAdding(true)}><Icon name="plus" size={18} />New bill</button></div>}
  </section>;
}

function Schedule({ desk, open }: { desk: Desk; open: (id: string) => void }) {
  const [date, setDate] = useState(todayInAddis());
  const [day, setDay] = useState<DeskAppointment[] | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    setDay(null); setError('');
    frontDeskApi.schedule(desk.organizationId, date, controller.signal).then(setDay)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [desk.organizationId, date]);
  return <div>
    <div className="form inline-form"><label htmlFor="sc-date">Day</label>
      <input id="sc-date" type="date" value={date} onChange={(event) => setDate(event.target.value)} /></div>
    {error && <div className="banner error" role="alert">{error}</div>}
    {day === null ? (!error && <Loading />) : day.length === 0
      ? <EmptyCard icon="visits" title="No visits" text="Nobody registered here is booked with this hospital's doctors that day." />
      : <section className="card list-card"><ul className="rows clickable">{day.map((a) => <li key={a.id} data-testid="desk-schedule-row">
        <button onClick={() => open(a.patientId)}><span><strong>{time(a.startsAt)} · {a.patientName}</strong>
          <span className="muted">{a.hospitalNumber ? `${a.hospitalNumber} · ` : ''}{a.doctorName} · {STATUS[a.status]}</span></span>
          <Icon name="chevron" /></button></li>)}</ul></section>}
  </div>;
}

function Payments({ desk }: { desk: Desk }) {
  const [date, setDate] = useState(todayInAddis());
  const [summary, setSummary] = useState<DaySummary | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    setSummary(null); setError('');
    frontDeskApi.daySummary(desk.organizationId, date, controller.signal).then(setSummary)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [desk.organizationId, date]);
  return <div>
    <div className="form inline-form"><label htmlFor="pm-date">Day</label>
      <input id="pm-date" type="date" max={todayInAddis()} value={date} onChange={(event) => setDate(event.target.value)} />
      <button className="button small" onClick={() => window.print()}>Print</button></div>
    {error && <div className="banner error" role="alert">{error}</div>}
    {!summary ? (!error && <Loading />) : <>
      <section className="card"><h2>Taken at the counter</h2>
        <p className="big-number" data-testid="day-total">{birr.format(summary.totalEtb)}</p>
        {summary.totals.length === 0 ? <p className="muted">No cash or card payments that day.</p>
          : <ul className="rows">{summary.totals.map((row) => <li key={`${row.receivedBy}-${row.method}`} data-testid="cashier-total">
            <span><strong>{row.receivedBy}</strong><span className="muted">{row.method === 'CASH' ? 'Cash' : 'Card'} · {row.count} {row.count === 1 ? 'payment' : 'payments'}</span></span>
            <span className="row-end"><strong>{birr.format(row.totalEtb)}</strong></span></li>)}</ul>}
      </section>
      {summary.payments.length > 0 && <section className="card"><h2>Receipts</h2>
        <ul className="rows">{summary.payments.map((p) => <li key={p.receipt}>
          <span><strong>{p.receipt} · {birr.format(p.amountEtb)}</strong>
            <span className="muted">{time(p.receivedAt)} · {p.patientName} · {p.description} · {p.method === 'CASH' ? 'Cash' : 'Card'}
              {p.reference ? ` · ${p.reference}` : ''} · {p.receivedBy}{p.status === 'REFUNDED' ? ' · Refunded' : ''}</span></span></li>)}</ul>
      </section>}
    </>}
  </div>;
}
