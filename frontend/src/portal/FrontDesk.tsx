import { FormEvent, useEffect, useState } from 'react';
import {
  DEPARTMENTS, Department, QueueEntry, departmentLabel, queueApi,
  CounterPayment, DaySummary, DeskAppointment, DeskPatient, DeskPatientDetail, FrontDesk as Desk, Membership, Slot,
  careApi, frontDeskApi, patientInvitationApi, CashCloseToday, cashCloseApi,
} from '../api';
import { Bill, portalApi } from './portalApi';
import { ConfirmButton, EmptyCard, Loading, PageTitle, birr, dateOnly, errorText, shortDate, time, todayInAddis } from './PatientPortal';
import { Icon } from './icons';
import { ReceiptHeader } from './HospitalSettings';
import { printOnly } from './print';

// The hospital front desk: registration, booking with the hospital's doctors, bills and payments at the counter.
// It shows no clinical information: health issues, medications, results and visit notes stay with the care team.

type Tab = 'queue' | 'patients' | 'schedule' | 'payments';
const STATUS: Record<DeskAppointment['status'], string> = {
  SCHEDULED: 'Scheduled', CANCELLED: 'Cancelled', COMPLETED: 'Completed', NO_SHOW: 'No-show',
};

export function FrontDesk({ memberships, notify }: { memberships: Membership[]; notify: (text: string) => void }) {
  const desks = memberships.filter((m) => m.role === 'FRONT_DESK' || m.role === 'ADMIN');
  const [organizationId, setOrganizationId] = useState(desks[0]?.organizationId ?? '');
  const [desk, setDesk] = useState<Desk | null>(null);
  const [tab, setTab] = useState<Tab>('queue');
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
    {desk?.settings?.todayHours && <p className="muted desk-hours" data-testid="desk-hours">
      <span className={`open-dot${desk.settings.openNow ? ' on' : ''}`} aria-hidden="true" />
      {desk.settings.openNow ? 'Open now' : 'Closed now'} · today {desk.settings.todayHours}</p>}
    {error && <div className="banner error" role="alert">{error}</div>}
    {!desk ? (!error && <Loading />) : <>
      <p className="muted">{desk.name} · You can see patients' details, visits here and bills. Health records stay with their care team.</p>
      <div className="tabs" role="tablist">
        {(['queue', 'patients', 'schedule', 'payments'] as Tab[]).map((id) => <button key={id} role="tab" aria-selected={tab === id}
          onClick={() => { setTab(id); if (id !== 'patients') setOpenPatient(null); }}>
          {id === 'queue' ? 'Queue today' : id === 'patients' ? 'Patients' : id === 'schedule' ? 'Appointments' : 'Payments today'}</button>)}
      </div>
      {tab === 'patients' && (openPatient
        ? <PatientPanel desk={desk} patientId={openPatient} back={() => setOpenPatient(null)} notify={notify} />
        : <Patients desk={desk} open={open} notify={notify} />)}
      {tab === 'queue' && <Queue desk={desk} open={open} notify={notify} />}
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
      <div className="two-col"><div><label htmlFor="fd-dob">Date of birth</label><input id="fd-dob" name="dob" type="date" min="1900-01-01" max={yesterdayInAddis()} required disabled={busy} /></div>
        <div><label htmlFor="fd-phone">Mobile phone</label><input id="fd-phone" name="phone" type="tel" maxLength={24} placeholder="09…" disabled={busy} /></div></div>
      <div className="two-col"><div><label htmlFor="fd-fayda">Fayda number (optional)</label><input id="fd-fayda" name="fayda" inputMode="numeric" maxLength={32} disabled={busy} /></div>
        <div><label htmlFor="fd-number">Hospital number {desk.settings?.autoNumber ? '' : '(optional)'}</label>
          <input id="fd-number" name="number" maxLength={40} pattern="[A-Za-z0-9/_\-]*" disabled={busy}
            placeholder={desk.settings?.nextHospitalNumber ? `Leave empty for ${desk.settings.nextHospitalNumber}` : undefined} /></div></div>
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

export function PatientPanel({ desk, patientId, back, notify }: { desk: Desk; patientId: string; back: () => void; notify: (text: string) => void }) {
  const [detail, setDetail] = useState<DeskPatientDetail | null>(null);
  const [bills, setBills] = useState<Bill[]>([]);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [receipt, setReceipt] = useState<(CounterPayment & { description?: string }) | null>(null);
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
    {!p.hasMyChartAccount && <InviteToMyChart desk={desk} patientId={patientId} phone={p.phoneNumber} pending={detail.invitation ?? null}
      sent={(text) => { notify(text); refresh(); }} />}
    {error && <div className="banner error" role="alert">{error}</div>}
    {receipt && <section className="card receipt-card" data-testid="counter-receipt" role="status" id="counter-receipt">
      {desk.settings && <ReceiptHeader receipt={desk.settings.receipt} />}
      <h2>Payment received</h2>
      <p><strong>Receipt {receipt.receipt}</strong></p>
      <p>{p.givenName} {p.familyName}{p.hospitalNumber ? ` · ${p.hospitalNumber}` : ''}</p>
      {receipt.description && <p>{receipt.description}</p>}
      <p>{birr.format(receipt.amountEtb)} · {receipt.method === 'CASH' ? 'Cash' : 'Card'}{receipt.reference ? ` · ${receipt.reference}` : ''}</p>
      <p className="muted">{shortDate(receipt.receivedAt)} {time(receipt.receivedAt)} · Received by {receipt.receivedBy}</p>
      {desk.settings?.receipt.footer && <p className="receipt-footer">{desk.settings.receipt.footer}</p>}
      <div className="actions no-print"><button className="button" onClick={() => printOnly(document.getElementById('counter-receipt'))}>Print receipt</button>
        <button className="button" onClick={() => setReceipt(null)}>Done</button></div>
    </section>}

    <CheckIn desk={desk} patientId={patientId} name={`${p.givenName} ${p.familyName}`} notify={notify} />

    <section className="card"><h2>Visits here</h2>
      {upcoming.length === 0 ? <p className="muted">No upcoming visits.</p>
        : <ul className="rows">{upcoming.map((a) => <li key={a.id} data-testid="desk-appointment">
          <span><strong>{shortDate(a.startsAt)} {time(a.startsAt)}</strong><span className="muted">{a.doctorName}</span></span>
          <span className="row-end"><ConfirmButton disabled={busy} label="Cancel" confirmLabel="Cancel visit"
            question={`Cancel the visit with ${a.doctorName}?`}
            onConfirm={() => void run(() => careApi.cancel(patientId, a.id), 'Visit cancelled.')} /></span></li>)}</ul>}
      {(detail.walkIns?.length ?? 0) > 0 && <details data-testid="walk-in-history"><summary>Walk-in visits ({detail.walkIns!.length})</summary>
        <ul className="rows">{detail.walkIns!.map((w) => <li key={w.id}><span><strong>{dateOnly(w.date)} · number {w.number}</strong>
          <span className="muted">{w.facility} · {departmentLabel(w.department)} · {w.doctor ?? 'Any doctor'} · {QUEUE_STATUS[w.status]}</span></span></li>)}</ul></details>}
      {past.length > 0 && <details><summary>Earlier visits ({past.length})</summary>
        <ul className="rows">{past.map((a) => <li key={a.id}><span><strong>{shortDate(a.startsAt)}</strong>
          <span className="muted">{a.doctorName} · {STATUS[a.status]}</span></span></li>)}</ul></details>}
      <Book desk={desk} patientId={patientId} busy={busy} run={run} />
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
  run: (work: () => Promise<unknown>, done: string) => Promise<boolean>; paid: (receipt: CounterPayment & { description?: string }) => void;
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
      setPaying(null); paid({ ...receipt, description: bill.description });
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
      {(desk.settings?.prices.length ?? 0) > 0 && <><label htmlFor="nb-price">From the price list</label>
        <select id="nb-price" defaultValue="" disabled={busy} onChange={(event) => {
          const item = desk.settings!.prices.find((p) => p.id === event.target.value);
          const form = event.target.form!;
          (form.elements.namedItem('description') as HTMLInputElement).value = item?.name ?? '';
          (form.elements.namedItem('amount') as HTMLInputElement).value = item ? String(item.amountEtb) : '';
        }}>
          <option value="">Choose a service, or type below</option>
          {desk.settings!.prices.map((p) => <option key={p.id} value={p.id}>{p.name} · {birr.format(p.amountEtb)}</option>)}</select></>}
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
    {date === todayInAddis() && <CloseCash desk={desk} />}
    <div className="toolbar no-print"><div className="field"><label htmlFor="pm-date">Day</label>
      <input id="pm-date" type="date" max={todayInAddis()} value={date} onChange={(event) => setDate(event.target.value)} /></div>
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

/** The cashier counts the drawer at the end of the day; MyChart compares it with the cash they took. */
function CloseCash({ desk }: { desk: Desk }) {
  const [state, setState] = useState<CashCloseToday | null>(null);
  const [counted, setCounted] = useState('');
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [reload, setReload] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    cashCloseApi.today(desk.organizationId, controller.signal).then(setState).catch(() => undefined);
    return () => controller.abort();
  }, [desk.organizationId, reload]);
  if (!state) return null;
  const close = state.close;
  if (close) {
    const diff = close.differenceEtb;
    return <section className="card quiet" data-testid="cash-closed"><h2>Your cash is closed for today</h2>
      <p>You counted <strong>{birr.format(close.countedEtb)}</strong>; MyChart expected {birr.format(close.expectedEtb)} from
        {` ${close.cashPayments} cash ${close.cashPayments === 1 ? 'payment' : 'payments'}`}.
        {diff === 0 ? ' It matches.' : <strong className="warn-text"> {diff > 0 ? `${birr.format(diff)} over` : `${birr.format(-diff)} short`}.</strong>}</p>
      {close.note && <p className="muted">Your note: {close.note}</p>}
      {state.cashEtb !== close.expectedEtb && <p className="warn-text">You took {birr.format(state.cashEtb - close.expectedEtb)} more cash after closing.
        Hand it over separately; your administrator sees it.</p>}
    </section>;
  }
  const amount = Number(counted.replace(',', '.'));
  const valid = counted.trim() !== '' && !Number.isNaN(amount) && amount >= 0;
  const differs = valid && Math.round(amount * 100) !== Math.round(state.cashEtb * 100);
  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true); setError('');
    try { await cashCloseApi.close(desk.organizationId, amount.toFixed(2), note); setReload((n) => n + 1); }
    catch (failure) { setError(errorText(failure)); }
    finally { setBusy(false); }
  };
  return <section className="card no-print" data-testid="close-cash"><h2>Close my cash</h2>
    <p className="muted">At the end of your shift, count the cash in your drawer. You took {state.cashPayments} cash
      {state.cashPayments === 1 ? ' payment' : ' payments'} today, so MyChart expects <strong>{birr.format(state.cashEtb)}</strong>.</p>
    {error && <div className="banner error" role="alert">{error}</div>}
    <form className="form" onSubmit={(event) => void submit(event)}>
      <div className="two-col">
        <div><label htmlFor="cc-counted">Cash you counted (ETB)</label>
          <input id="cc-counted" inputMode="decimal" value={counted} onChange={(event) => setCounted(event.target.value)} placeholder="e.g. 1250.00" /></div>
        <div><label htmlFor="cc-note">Note {differs ? '(needed: the cash doesn\'t match)' : '(optional)'}</label>
          <input id="cc-note" maxLength={300} value={note} onChange={(event) => setNote(event.target.value)} placeholder="e.g. gave change from my own money" /></div>
      </div>
      {differs && <p className="warn-text">{amount > state.cashEtb ? `${birr.format(amount - state.cashEtb)} over` : `${birr.format(state.cashEtb - amount)} short`}</p>}
      <div className="actions"><button className="button primary" disabled={busy || !valid || (differs && !note.trim())}>Close my cash</button></div>
    </form>
  </section>;
}

const yesterdayInAddis = () => {
  const d = new Date(`${todayInAddis()}T12:00:00Z`); d.setUTCDate(d.getUTCDate() - 1); return d.toISOString().slice(0, 10);
};

/** Sends the patient a link to open their MyChart account, by text or email. */
function InviteToMyChart({ desk, patientId, phone, pending, sent }: { desk: Desk; patientId: string; phone: string | null;
  pending: { channel: 'EMAIL' | 'SMS'; sentTo: string; sentAt: string; expiresAt: string } | null; sent: (text: string) => void }) {
  const [open, setOpen] = useState(false);
  const [channel, setChannel] = useState<'SMS' | 'EMAIL'>(phone ? 'SMS' : 'EMAIL');
  const [emailAddress, setEmailAddress] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const send = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true); setError('');
    try {
      const done = await patientInvitationApi.invite(desk.organizationId, patientId, channel, channel === 'EMAIL' ? emailAddress.trim() : undefined);
      setOpen(false); setEmailAddress('');
      sent(`Invitation sent to ${done.sentTo}. It works for 7 days.`);
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  };
  return <section className="card" data-testid="invite-to-mychart"><h2>Invite to MyChart</h2>
    <p className="muted">With MyChart, the patient sees their visits, results and bills on their phone, pays online and gets reminders.</p>
    {pending && <p data-testid="invitation-pending">Invitation sent to <strong>{pending.sentTo}</strong> on {shortDate(pending.sentAt)}.
      It works until {shortDate(pending.expiresAt)}. Sending a new one replaces it.</p>}
    {!open ? <div className="actions"><button className="button" onClick={() => setOpen(true)}>{pending ? 'Send again' : 'Invite to MyChart'}</button></div>
      : <form className="form" onSubmit={(event) => void send(event)}>
        <fieldset className="choice"><legend>Send the invitation by</legend>
          <label><input type="radio" name="channel" checked={channel === 'SMS'} disabled={!phone || busy} onChange={() => setChannel('SMS')} />
            Text message{phone ? ` to ${phone}` : ' (add a phone number first)'}</label>
          <label><input type="radio" name="channel" checked={channel === 'EMAIL'} disabled={busy} onChange={() => setChannel('EMAIL')} /> Email</label>
        </fieldset>
        {channel === 'EMAIL' && <><label htmlFor="inv-email">Patient's email address</label>
          <input id="inv-email" type="email" required maxLength={254} value={emailAddress} onChange={(event) => setEmailAddress(event.target.value)} disabled={busy} /></>}
        <p className="hint">The link works once, for 7 days. The patient also needs their date of birth to open the account.
          Ask the patient first; only send it to their own phone or email.</p>
        {error && <p className="field-error" role="alert">{error}</p>}
        <div className="actions"><button className="button primary" disabled={busy}>{busy ? 'Sending…' : 'Send invitation'}</button>
          <button type="button" className="button" onClick={() => setOpen(false)} disabled={busy}>Cancel</button></div>
      </form>}
  </section>;
}

const minutesSince = (iso: string) => Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 60000));
const waited = (iso: string) => { const m = minutesSince(iso); return m < 60 ? `${m} min` : `${Math.floor(m / 60)} h ${m % 60} min`; };
const QUEUE_STATUS: Record<QueueEntry['status'], string> = { WAITING: 'Waiting', WITH_DOCTOR: 'With doctor', DONE: 'Seen', LEFT: 'Left' };

/** Walk-ins: check the patient in now, with a department and, if they want, a doctor. */
function CheckIn({ desk, patientId, name, notify }: { desk: Desk; patientId: string; name: string; notify: (text: string) => void }) {
  const departments = desk.settings?.departments ?? DEPARTMENTS.map((d) => d.id);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [entry, setEntry] = useState<QueueEntry | null>(null);
  const [facilityId, setFacilityId] = useState(desk.facilities[0]?.id ?? '');
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const f = new FormData(event.currentTarget);
    setBusy(true); setError('');
    try {
      const made = await queueApi.checkIn(desk.organizationId, { patientId, facilityId, department: f.get('department') as Department,
        doctorId: String(f.get('doctor') ?? '') || null, reason: String(f.get('reason') ?? '').trim() });
      setEntry(made);
      notify(`${name} is number ${made.number} in the queue.`);
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }
  if (desk.facilities.length === 0) return null;
  if (entry) return <section className="card queue-ticket" data-testid="queue-ticket" role="status" id="queue-ticket">
    <p className="ticket-hospital">{desk.settings?.receipt.name ?? desk.name}</p>
    <p className="muted">Queue number</p>
    <p className="queue-number">{entry.number}</p>
    <p><strong>{name}</strong> · {departmentLabel(entry.department)} · {entry.requestedDoctor ?? 'Any doctor'}
      {entry.appointmentAt ? ` · appointment at ${time(entry.appointmentAt)}` : ''}</p>
    <p className="muted">{entry.facilityName} · {shortDate(entry.checkedInAt)} {time(entry.checkedInAt)} · Please wait to be called.</p>
    <div className="actions no-print"><button className="button" onClick={() => printOnly(document.getElementById('queue-ticket'))}>Print ticket</button>
      <button className="button" onClick={() => setEntry(null)}>Done</button></div>
  </section>;
  return <section className="card" data-testid="check-in"><h2>Check in now</h2>
    <p className="muted">For walk-ins and for booked patients who have arrived. They get the next number for today.</p>
    <form className="form" onSubmit={(event) => void submit(event)}>
      <div className="two-col">
        <div><label htmlFor="ci-department">Department</label>
          <select id="ci-department" name="department" defaultValue={departments.includes('GENERAL_OPD') ? 'GENERAL_OPD' : departments[0]} disabled={busy}>
            {DEPARTMENTS.filter((d) => departments.includes(d.id)).map((d) => <option key={d.id} value={d.id}>{d.label}</option>)}</select></div>
        <div><label htmlFor="ci-doctor">Doctor</label>
          <select id="ci-doctor" name="doctor" defaultValue="" disabled={busy}>
            <option value="">Any doctor (next available)</option>
            {desk.doctors.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}</select></div>
      </div>
      {desk.facilities.length > 1 && <><label htmlFor="ci-facility">Where</label>
        <select id="ci-facility" value={facilityId} onChange={(event) => setFacilityId(event.target.value)} disabled={busy}>
          {desk.facilities.map((f) => <option key={f.id} value={f.id}>{f.name}</option>)}</select></>}
      <label htmlFor="ci-reason">Reason for visit (optional)</label>
      <input id="ci-reason" name="reason" maxLength={200} placeholder="e.g. fever, follow-up, lab test" disabled={busy} />
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions"><button className="button primary" disabled={busy}>Check in</button></div>
    </form>
  </section>;
}

/** Today's queue at a facility, refreshed every 20 seconds. */
function Queue({ desk, open, notify }: { desk: Desk; open: (id: string) => void; notify: (text: string) => void }) {
  const [facilityId, setFacilityId] = useState(desk.facilities[0]?.id ?? '');
  const [entries, setEntries] = useState<QueueEntry[] | null>(null);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    if (!facilityId) return;
    const controller = new AbortController();
    const load = () => queueApi.day(desk.organizationId, facilityId, controller.signal).then(setEntries)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    void load();
    const timer = window.setInterval(() => void load(), 20000);
    return () => { controller.abort(); window.clearInterval(timer); };
  }, [desk.organizationId, facilityId, version]);
  if (desk.facilities.length === 0) return <EmptyCard icon="visits" title="No facility" text="This organization has no active hospital or clinic." />;
  const waiting = entries?.filter((e) => e.status === 'WAITING') ?? [];
  const seeing = entries?.filter((e) => e.status === 'WITH_DOCTOR') ?? [];
  const finished = entries?.filter((e) => e.status === 'DONE' || e.status === 'LEFT') ?? [];
  const row = (e: QueueEntry) => <li key={e.id} data-testid="queue-row" className={`queue-row queue-${e.status.toLowerCase()}`}>
    <button onClick={() => open(e.patientId)}><span className="queue-badge">{e.number}</span>
      <span><strong>{e.patientName}</strong>
        <span className="muted">{e.hospitalNumber ? `${e.hospitalNumber} · ` : ''}{departmentLabel(e.department)} · {e.doctor ?? e.requestedDoctor ?? 'Any doctor'}
          {e.reason ? ` · ${e.reason}` : ''}</span>
        <span className="muted">{QUEUE_STATUS[e.status]}{e.status === 'WAITING' ? ` ${waited(e.checkedInAt)}` : ''}
          {e.status === 'WITH_DOCTOR' && e.calledAt ? ` since ${time(e.calledAt)}` : ''}{e.appointmentAt ? ` · booked ${time(e.appointmentAt)}` : ''}</span></span></button>
    {e.status === 'WAITING' && <span className="row-end"><ConfirmButton disabled={busy} label="Left" confirmLabel="Mark as left"
      question={`${e.patientName} left without being seen?`}
      onConfirm={() => { setBusy(true); void queueApi.leftAtDesk(desk.organizationId, e.id).then(() => { notify(`${e.patientName} marked as left.`); setVersion((v) => v + 1); })
        .catch((failure: unknown) => setError(errorText(failure))).finally(() => setBusy(false)); }} /></span>}
  </li>;
  return <div data-testid="queue">
    {desk.facilities.length > 1 && <div className="form inline-form"><label htmlFor="q-facility">Where</label>
      <select id="q-facility" value={facilityId} onChange={(event) => setFacilityId(event.target.value)}>
        {desk.facilities.map((f) => <option key={f.id} value={f.id}>{f.name}</option>)}</select></div>}
    <div className="queue-stats">
      <div><span className="queue-stat">{waiting.length}</span><span className="muted">waiting</span></div>
      <div><span className="queue-stat">{seeing.length}</span><span className="muted">with a doctor</span></div>
      <div><span className="queue-stat">{finished.filter((e) => e.status === 'DONE').length}</span><span className="muted">seen today</span></div>
      <div><span className="queue-stat">{waiting.length ? waited(waiting[0].checkedInAt) : '–'}</span><span className="muted">longest wait</span></div>
    </div>
    <p className="muted">To check someone in, find them under <strong>Patients</strong> (or register them) and click <strong>Check in</strong>.</p>
    {error && <div className="banner error" role="alert">{error}</div>}
    {entries === null ? (!error && <Loading />) : entries.length === 0
      ? <EmptyCard icon="visits" title="Nobody checked in yet today" text="Patients you check in appear here in order." />
      : <>
        {waiting.length > 0 && <section className="card list-card"><h2>Waiting</h2><ul className="rows clickable">{waiting.map(row)}</ul></section>}
        {seeing.length > 0 && <section className="card list-card"><h2>With a doctor</h2><ul className="rows clickable">{seeing.map(row)}</ul></section>}
        {finished.length > 0 && <details className="card"><summary>Seen or left today ({finished.length})</summary><ul className="rows clickable">{finished.map(row)}</ul></details>}
      </>}
  </div>;
}
