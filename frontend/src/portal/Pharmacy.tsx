import { FormEvent, useEffect, useState } from 'react';
import { Pharmacy, PharmacyOrder, PharmacyOrderStatus, openPharmacyStatus, pharmacyApi } from '../api';
import { ConfirmButton, EmptyCard, Loading, PageTitle, birr, dateOnly, errorText, shortDate, time } from './PatientPortal';
import { Icon } from './icons';
import { t } from '../i18n';

// Electronic prescriptions to a pharmacy. Patients and their care team send an active medication to a licensed
// pharmacy; the pharmacy accepts it with a price, marks it ready, and a pharmacist hands it over for the pickup code.

interface Med { id: string; name: string; dose: string; status?: string; prescribedBy?: string | null }

const STATUS_TEXT: Record<PharmacyOrderStatus, string> = {
  SENT: 'Sent, waiting for the pharmacy', ACCEPTED: 'Accepted, being prepared', READY: 'Ready to pick up',
  DISPENSED: 'Picked up', DECLINED: 'The pharmacy can\'t fill it', CANCELLED: 'Cancelled',
};
const place = (p: Pharmacy) => [p.subCity, p.city].filter(Boolean).join(', ');

/** On the patient's Medications page and in the doctor's chart: the chosen pharmacy and each prescription's progress. */
export function PrescriptionPanel({ patientId, medications, notify, clinician = false }: {
  patientId: string; medications: Med[]; notify: (text: string) => void; clinician?: boolean;
}) {
  const [data, setData] = useState<{ preferredPharmacy: Pharmacy | null; orders: PharmacyOrder[] } | null>(null);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [choosing, setChoosing] = useState(false);
  const [sending, setSending] = useState<string | null>(null);
  // Another patient's prescriptions never stay on screen while the next record loads.
  const [shownFor, setShownFor] = useState(patientId);
  if (shownFor !== patientId) { setShownFor(patientId); setData(null); setError(''); setSending(null); setChoosing(false); }
  useEffect(() => {
    const controller = new AbortController();
    pharmacyApi.forPatient(patientId, controller.signal).then(setData)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [patientId, version]);
  const run = async (work: () => Promise<unknown>, done: string) => {
    setBusy(true); setError('');
    try { await work(); notify(done); setVersion((v) => v + 1); return true; }
    catch (failure) { setError(errorText(failure)); return false; } finally { setBusy(false); }
  };
  if (!data) return error ? <div className="banner error" role="alert">{error}</div> : <Loading />;

  const open = new Map(data.orders.filter((o) => openPharmacyStatus(o.status)).map((o) => [o.medicationId, o]));
  const sendable = medications.filter((m) => (m.status ?? 'ACTIVE') === 'ACTIVE' && !open.has(m.id) && m.prescribedBy);
  const preferred = data.preferredPharmacy;

  return <section className="card" data-testid="prescriptions">
    <h2>{t('Pharmacy')}</h2>
    <div className="pharmacy-choice">
      <span><span className="muted">{clinician ? t('Patient\'s pharmacy') : t('Your pharmacy')}</span>
        <strong>{preferred ? preferred.name : t('Not chosen yet')}</strong>
        {preferred && <span className="muted">{place(preferred)}{preferred.phone ? ` · ${preferred.phone}` : ''}</span>}</span>
      <button className="button small" onClick={() => setChoosing((v) => !v)}>{preferred ? t('Change') : t('Choose a pharmacy')}</button>
    </div>
    {choosing && <PharmacyPicker busy={busy} onPick={(p) => void run(() => pharmacyApi.setPreferred(patientId, p.id), t('{0} is now the pharmacy.', { 0: String(p.name) }))
      .then((ok) => { if (ok) setChoosing(false); })} />}
    {error && <p className="field-error" role="alert">{error}</p>}

    {data.orders.length > 0 && <ul className="rows">{data.orders.slice(0, 12).map((o) => <li key={o.id} data-testid="prescription-order">
      <span><strong>{o.medicationName} <span className="muted">{o.dose}</span></strong>
        <span className={`rx-status rx-${o.status.toLowerCase()}`}>{t(String(STATUS_TEXT[o.status]))}</span>
        <span className="muted">{o.pharmacy.name} · {o.serialNumber}{' · '}{t('sent')}{' '}{shortDate(o.sentAt)}{o.refill ? ` · ${t('refill')}` : ''}
          {o.priceEtb !== null ? ` · ${birr.format(o.priceEtb)}${o.payment === 'AT_PHARMACY' ? ', paid at the pharmacy' : ''}` : ''}</span>
        {o.pharmacyNote && <span className="muted">{t('Pharmacy:')}{' '}{o.pharmacyNote}</span>}
        {o.payment === 'DUE' && openPharmacyStatus(o.status) && <span className="rx-pay" data-testid="prescription-pay">{t('Not paid yet')}{' · '}<a href="#billing">{t('Pay now in Billing')}</a>{clinician ? '' : t(' or at the pharmacy')}</span>}
        {o.payment === 'PAID' && <span className="rx-paid" data-testid="prescription-paid">{t('Paid')}{o.receipt ? ` · ${t('receipt {0}', { 0: String(o.receipt) })}` : ''}</span>}
        {o.status === 'READY' && o.pickupCode && <span className="pickup-code" data-testid="pickup-code">{t('Pickup code')}{' '}<strong>{o.pickupCode}</strong>{' · '}{t('Show it with your ID at the pharmacy')}</span>}
      </span>
      {openPharmacyStatus(o.status) && <span className="row-end"><ConfirmButton disabled={busy} label={t('Cancel')} confirmLabel={t('Cancel it')}
        question={t('Cancel this prescription at {0}?', { 0: String(o.pharmacy.name) })}
        onConfirm={() => void run(() => pharmacyApi.cancel(patientId, o.id), t('Prescription cancelled.'))} /></span>}
    </li>)}</ul>}

    {sendable.length > 0 && <div className="form">
      <h3>{t('Send a prescription')}</h3>
      {sendable.map((m) => sending === m.id
        ? <SendForm key={m.id} medication={m} preferred={preferred} busy={busy} cancel={() => setSending(null)}
          send={(pharmacyId, name) => void run(() => pharmacyApi.send(patientId, m.id, pharmacyId), t('{0} sent to {1}.', { 0: String(m.name), 1: String(name) }))
            .then((ok) => { if (ok) setSending(null); })} />
        : <div key={m.id} className="input-row send-row"><span>{m.name} <span className="muted">{m.dose}</span></span>
          <button className="button small" disabled={busy} onClick={() => setSending(m.id)}>{t('Send to a pharmacy')}</button></div>)}
      <p className="hint">{t('Controlled medicines (such as tramadol or diazepam) still need a paper prescription.')}</p>
    </div>}
  </section>;
}

function SendForm({ medication, preferred, busy, send, cancel }: {
  medication: Med; preferred: Pharmacy | null; busy: boolean; send: (pharmacyId: string, name: string) => void; cancel: () => void;
}) {
  const [other, setOther] = useState<Pharmacy | null>(null);
  const [picking, setPicking] = useState(!preferred);
  const target = other ?? preferred;
  return <div className="send-form" data-testid="send-prescription">
    <p><strong>{medication.name}</strong> <span className="muted">{medication.dose}</span></p>
    {picking ? <PharmacyPicker busy={busy} onPick={(p) => { setOther(p); setPicking(false); }} />
      : target && <p>{t('To')}{' '}<strong>{target.name}</strong> <span className="muted">{place(target)}</span>{' '}
        <button className="link" onClick={() => setPicking(true)}>{t('Choose another')}</button></p>}
    <div className="actions">
      <button className="button primary" disabled={busy || !target || picking} onClick={() => target && send(target.id, target.name)}>{t('Send')}</button>
      <button className="button" onClick={cancel}>{t('Cancel')}</button></div>
  </div>;
}

function PharmacyPicker({ busy, onPick }: { busy: boolean; onPick: (pharmacy: Pharmacy) => void }) {
  const [query, setQuery] = useState('');
  const [submitted, setSubmitted] = useState('');
  const [found, setFound] = useState<Pharmacy[] | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    setFound(null); setError('');
    pharmacyApi.directory(submitted, controller.signal).then(setFound)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [submitted]);
  return <div className="pharmacy-picker" data-testid="pharmacy-picker">
    <form className="search" role="search" onSubmit={(event) => { event.preventDefault(); setSubmitted(query.trim()); }}>
      <Icon name="search" size={20} />
      <input aria-label={t('Search pharmacies')} placeholder={t('Pharmacy name, sub-city or city')} maxLength={80}
        value={query} onChange={(event) => setQuery(event.target.value)} />
      <button className="button small">{t('Search')}</button>
    </form>
    {error && <p className="field-error" role="alert">{error}</p>}
    {found === null ? (!error && <Loading />) : found.length === 0 ? <p className="muted">{t('No licensed pharmacies found in MyChart.')}</p>
      : <ul className="rows">{found.map((p) => <li key={p.id} data-testid="pharmacy-option"><span><strong>{p.name}</strong>
        <span className="muted">{place(p)}{p.phone ? ` · ${p.phone}` : ''}</span></span>
        <span className="row-end"><button className="button small" disabled={busy} onClick={() => onPick(p)}>{t('Choose')}</button></span></li>)}</ul>}
  </div>;
}

/* ------------------------------ Pharmacy staff ------------------------------ */

type Queue = 'new' | 'preparing' | 'ready' | 'done';

export function PharmacyWorkspace({ notify }: { notify: (text: string) => void }) {
  const [places, setPlaces] = useState<Pharmacy[] | null>(null);
  const [pharmacyId, setPharmacyId] = useState('');
  const [tab, setTab] = useState<Queue>('new');
  const [orders, setOrders] = useState<PharmacyOrder[] | null>(null);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    pharmacyApi.workplaces(controller.signal).then((list) => { setPlaces(list); setPharmacyId((id) => id || list[0]?.id || ''); })
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, []);
  useEffect(() => {
    if (!pharmacyId) return;
    const controller = new AbortController();
    setOrders(null);
    pharmacyApi.queue(pharmacyId, tab === 'done', controller.signal).then(setOrders)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [pharmacyId, tab, version]);
  const run = async (work: () => Promise<unknown>, done: string) => {
    setBusy(true); setError('');
    try { await work(); notify(done); setVersion((v) => v + 1); return true; }
    catch (failure) { setError(errorText(failure)); return false; } finally { setBusy(false); }
  };

  if (places === null) return error ? <div className="banner error" role="alert">{error}</div> : <Loading />;
  if (places.length === 0) return <EmptyCard icon="medications" title={t('No pharmacy')} text={t('You are not a pharmacist at a pharmacy in MyChart.')} />;
  const wanted: Record<Queue, PharmacyOrderStatus[]> = {
    new: ['SENT'], preparing: ['ACCEPTED'], ready: ['READY'], done: ['DISPENSED', 'DECLINED', 'CANCELLED'],
  };
  const shown = orders?.filter((o) => wanted[tab].includes(o.status)) ?? null;
  const pharmacy = places.find((p) => p.id === pharmacyId);

  return <div data-testid="pharmacy-workspace">
    <PageTitle back={false} title={t('Prescriptions')} icon="medications" />
    {places.length > 1 && <div className="form inline-form"><label htmlFor="rx-place">{t('Pharmacy')}</label>
      <select id="rx-place" value={pharmacyId} onChange={(event) => setPharmacyId(event.target.value)}>
        {places.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}</select></div>}
    <p className="muted">{pharmacy?.name}{' · '}{t('You see the prescriptions sent here, not patients\' health records. Check the patient\'s ID at pickup.')}</p>
    <div className="tabs" role="tablist">
      {([['new', 'New'], ['preparing', 'Preparing'], ['ready', 'Ready'], ['done', 'Done']] as [Queue, string][])
        .map(([id, label]) => <button key={id} role="tab" aria-selected={tab === id} onClick={() => setTab(id)}>{t(String(label))}</button>)}
    </div>
    {error && <div className="banner error" role="alert">{error}</div>}
    {shown === null ? <Loading /> : shown.length === 0
      ? <EmptyCard icon="medications" title={t('Nothing here')} text={tab === 'new' ? t('New prescriptions appear here.') : t('No prescriptions in this list.')} />
      : <div className="stack">{shown.map((o) => <QueueCard key={o.id} order={o} busy={busy}
        accept={(price, note) => run(() => pharmacyApi.accept(pharmacyId, o.id, price, note), t('Accepted {0}.', { 0: String(o.serialNumber) }))}
        decline={(reason) => run(() => pharmacyApi.decline(pharmacyId, o.id, reason), t('Declined {0}.', { 0: String(o.serialNumber) }))}
        ready={() => run(() => pharmacyApi.ready(pharmacyId, o.id), t('{0} is ready. The patient was told.', { 0: String(o.serialNumber) }))}
        dispense={(code, paidWith, reference) => run(() => pharmacyApi.dispense(pharmacyId, o.id, code, paidWith, reference),
          t('Handed over {0}{1}.', { 0: String(o.serialNumber), 1: String(paidWith ? ', payment recorded' : '') }))} />)}</div>}
  </div>;
}

function QueueCard({ order: o, busy, accept, decline, ready, dispense }: {
  order: PharmacyOrder; busy: boolean; accept: (price: string, note: string) => Promise<boolean>;
  decline: (reason: string) => Promise<boolean>; ready: () => Promise<boolean>;
  dispense: (code: string, paidWith: 'CASH' | 'CARD' | null, reference: string) => Promise<boolean>;
}) {
  const [declining, setDeclining] = useState(false);
  const submit = (handler: (f: FormData) => Promise<boolean>) => (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const form = event.currentTarget;
    void handler(new FormData(form)).then((ok) => { if (ok) form.reset(); });
  };
  return <section className="card rx-card" data-testid="rx-card">
    <h2>{o.medicationName} <span className="muted">{o.dose}</span></h2>
    <p>{o.instructions}</p>
    <dl className="details">
      <div><dt>{t('Patient')}</dt><dd>{o.patientName}{o.patientDateOfBirth ? t(', born {0}', { 0: String(dateOnly(o.patientDateOfBirth)) }) : ''}</dd></div>
      <div><dt>{t('Prescriber')}</dt><dd>{o.prescriber ?? t('Unknown')}</dd></div>
      <div><dt>{t('Prescription')}</dt><dd>{o.serialNumber}{o.refill ? ` · ${t('refill')}` : ''}</dd></div>
      <div><dt>{t('Received')}</dt><dd>{shortDate(o.sentAt)} {time(o.sentAt)}</dd></div>
      {o.priceEtb !== null && <div><dt>{t('Price')}</dt><dd>{birr.format(o.priceEtb)}</dd></div>}
      {o.payment && <div><dt>{t('Payment')}</dt><dd data-testid="rx-payment">{o.payment === 'PAID' ? t('Paid{0}', { 0: String(o.receipt ? `, receipt ${o.receipt}` : '') })
        : o.payment === 'DUE' ? t('Not paid yet (the patient can pay in MyChart or here)') : o.payment === 'VOID' ? t('Bill voided') : t('Pay at the pharmacy')}</dd></div>}
      {o.pharmacyNote && <div><dt>{t('Note')}</dt><dd>{o.pharmacyNote}</dd></div>}
      {!openPharmacyStatus(o.status) && <div><dt>{t('Outcome')}</dt><dd>{t(String(STATUS_TEXT[o.status]))}{o.closedAt ? `, ${shortDate(o.closedAt)}` : ''}</dd></div>}
    </dl>
    {o.status === 'SENT' && !declining && <form className="form" onSubmit={submit((f) => accept(String(f.get('price') ?? ''), String(f.get('note') ?? '').trim()))}>
      <div className="two-col"><div><label htmlFor={`price-${o.id}`}>{t('Price (ETB)')}</label>
        <input id={`price-${o.id}`} name="price" type="number" min="0" max="1000000" step="0.01" required disabled={busy} /></div>
        <div><label htmlFor={`note-${o.id}`}>{t('Note for the patient (optional)')}</label>
          <input id={`note-${o.id}`} name="note" maxLength={300} placeholder={t('e.g. generic brand')} disabled={busy} /></div></div>
      <div className="actions"><button className="button primary" disabled={busy}>{t('Accept')}</button>
        <button type="button" className="button" onClick={() => setDeclining(true)}>{t('Can\'t fill it')}</button></div>
    </form>}
    {declining && openPharmacyStatus(o.status) && <form className="form" onSubmit={submit((f) => decline(String(f.get('reason') ?? '').trim()))}>
      <label htmlFor={`reason-${o.id}`}>{t('Why? The patient sees this and can send it elsewhere.')}</label>
      <input id={`reason-${o.id}`} name="reason" required maxLength={300} placeholder={t('e.g. Out of stock')} disabled={busy} />
      <div className="actions"><button className="button primary" disabled={busy}>{t('Decline')}</button>
        <button type="button" className="button" onClick={() => setDeclining(false)}>{t('Back')}</button></div>
    </form>}
    {o.status === 'ACCEPTED' && <div className="actions">
      <button className="button primary" disabled={busy} onClick={() => void ready()}>{t('Ready for pickup')}</button></div>}
    {o.status === 'READY' && <form className="form" onSubmit={submit((f) => dispense(String(f.get('code') ?? '').trim(),
      o.payment === 'DUE' ? (f.get('paid') as 'CASH' | 'CARD') : null, String(f.get('reference') ?? '').trim()))}>
      {o.payment === 'DUE' && <>
        <fieldset className="choice"><legend>{t('Not paid yet. How does the patient pay')}{' '}{o.priceEtb !== null ? birr.format(o.priceEtb) : ''}?</legend>
          <label><input type="radio" name="paid" value="CASH" defaultChecked />{' '}{t('Cash')}</label>
          <label><input type="radio" name="paid" value="CARD" />{' '}{t('Card')}</label></fieldset>
        <label htmlFor={`ref-${o.id}`}>{t('Card slip or reference (optional)')}</label>
        <input id={`ref-${o.id}`} name="reference" maxLength={100} disabled={busy} />
      </>}
      <label htmlFor={`code-${o.id}`}>{t('Pickup code from the patient')}</label>
      <div className="input-row"><input id={`code-${o.id}`} name="code" inputMode="numeric" pattern="[0-9]{6}" maxLength={6}
        required autoComplete="off" disabled={busy} />
        <button className="button primary" disabled={busy}>{t('Hand over')}</button></div>
      <p className="hint">{t('Only a pharmacist or the pharmacy manager can hand medicine over. Check the patient\'s ID matches the name above.')}</p>
    </form>}
  </section>;
}
