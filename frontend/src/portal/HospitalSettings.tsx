import { FormEvent, useEffect, useState } from 'react';
import { DEPARTMENTS, Department, HospitalSettings as Settings, OpeningDay, PriceItem, departmentLabel, settingsApi } from '../api';
import { Loading, birr, errorText, shortDate, time } from './PatientPortal';
import { t } from '../i18n';

// A hospital's own settings, kept by its administrators: departments, hospital numbers, receipt header,
// opening hours and the price list. The front desk uses all of them.

const DAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
const WEEKDAYS: OpeningDay[] = DAYS.map((_, i) => i < 5 ? { open: true, opens: '08:00', closes: '17:00' }
  : i === 5 ? { open: true, opens: '08:00', closes: '12:00' } : { open: false, opens: null, closes: null });

export function HospitalSettingsPanel({ organizationId, notify }: { organizationId: string; notify: (text: string) => void }) {
  const [settings, setSettings] = useState<Settings | null>(null);
  const [error, setError] = useState('');
  const [reload, setReload] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    settingsApi.get(organizationId, controller.signal).then(setSettings)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [organizationId, reload]);
  if (!settings) return error ? <div className="banner error" role="alert">{error}</div> : <Loading />;
  return <div data-testid="hospital-settings">
    <GeneralSettings key={settings.updatedAt} organizationId={organizationId} settings={settings}
      saved={(next) => { setSettings(next); notify(t('Settings saved.')); }} />
    <PriceList organizationId={organizationId} settings={settings} changed={() => setReload((n) => n + 1)} notify={notify} />
  </div>;
}

function GeneralSettings({ organizationId, settings, saved }: { organizationId: string; settings: Settings; saved: (s: Settings) => void }) {
  const [departments, setDepartments] = useState<Department[]>(settings.departments);
  const [autoNumber, setAutoNumber] = useState(settings.autoNumber);
  const [prefix, setPrefix] = useState(settings.numberPrefix ?? '');
  const [next, setNext] = useState(String(settings.nextNumber));
  const [receipt, setReceipt] = useState({ name: settings.receipt.name ?? '', address: settings.receipt.address ?? '',
    phone: settings.receipt.phone ?? '', tin: settings.receipt.tin ?? '', footer: settings.receipt.footer ?? '' });
  const [hours, setHours] = useState<OpeningDay[] | null>(settings.openingHours);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  const nextNumber = Number(next);
  const preview = `${prefix.toUpperCase()}${String(Number.isFinite(nextNumber) && nextNumber > 0 ? Math.floor(nextNumber) : 1).padStart(6, '0')}`;
  const toggle = (d: Department) => setDepartments((list) => list.includes(d) ? list.filter((x) => x !== d) : [...list, d]);
  const setDay = (i: number, change: Partial<OpeningDay>) =>
    setHours((list) => list && list.map((d, j) => j === i ? { ...d, ...change } : d));

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true); setError('');
    try {
      saved(await settingsApi.update(organizationId, { departments, autoNumber, numberPrefix: prefix, nextNumber: Math.floor(nextNumber),
        receiptName: receipt.name, receiptAddress: receipt.address, receiptPhone: receipt.phone, receiptTin: receipt.tin,
        receiptFooter: receipt.footer, openingHours: hours }));
    } catch (failure) { setError(errorText(failure)); }
    finally { setBusy(false); }
  };

  return <form className="stack" onSubmit={(event) => void submit(event)} data-testid="general-settings">
    <section className="card"><h2>{t('Departments')}</h2>
      <p className="muted">{t('The front desk checks walk-ins in to these. Untick the ones this hospital doesn\'t run.')}</p>
      <div className="check-grid">{DEPARTMENTS.map((d) => <label key={d.id} className="check">
        <input type="checkbox" checked={departments.includes(d.id)} onChange={() => toggle(d.id)} disabled={busy} /> {t(String(d.label))}</label>)}</div>
      {departments.length === 0 && <p className="warn-text">{t('Choose at least one department.')}</p>}
    </section>

    <section className="card form"><h2>{t('Hospital numbers')}</h2>
      <label className="check"><input id="hs-auto" type="checkbox" checked={autoNumber} onChange={(event) => setAutoNumber(event.target.checked)} disabled={busy} />{t('Give each new patient the next number automatically')}</label>
      <p className="muted">{t('The front desk can still type a number, for example from an old paper card. Numbers already in use are skipped.')}</p>
      <div className="two-col">
        <div><label htmlFor="hs-prefix">{t('Prefix')}</label>
          <input id="hs-prefix" value={prefix} maxLength={10} onChange={(event) => setPrefix(event.target.value.toUpperCase())}
            pattern="[A-Za-z0-9/_\-]*" placeholder={t('e.g. BFH-')} disabled={busy} /></div>
        <div><label htmlFor="hs-next">{t('Next number')}</label>
          <input id="hs-next" type="number" min={1} max={999999999} value={next} onChange={(event) => setNext(event.target.value)} disabled={busy} /></div>
      </div>
      <p>{autoNumber ? <>{t('The next patient gets')}{' '}<strong data-testid="number-preview">{preview}</strong>.</> : t('Off: the front desk types numbers by hand, or leaves them empty.')}</p>
    </section>

    <section className="card form"><h2>{t('Receipt header')}</h2>
      <p className="muted">{t('Printed at the top of every receipt from the front desk.')}</p>
      <div className="two-col">
        <div><label htmlFor="hs-rname">{t('Name on receipts')}</label>
          <input id="hs-rname" maxLength={120} value={receipt.name} onChange={(event) => setReceipt({ ...receipt, name: event.target.value })} disabled={busy} /></div>
        <div><label htmlFor="hs-rtin">{t('TIN (10 digits)')}</label>
          <input id="hs-rtin" inputMode="numeric" maxLength={10} pattern="\d{10}" value={receipt.tin}
            onChange={(event) => setReceipt({ ...receipt, tin: event.target.value.replace(/\D/g, '') })} disabled={busy} /></div>
        <div><label htmlFor="hs-raddress">{t('Address')}</label>
          <input id="hs-raddress" maxLength={200} value={receipt.address} onChange={(event) => setReceipt({ ...receipt, address: event.target.value })} disabled={busy} /></div>
        <div><label htmlFor="hs-rphone">{t('Phone')}</label>
          <input id="hs-rphone" maxLength={40} value={receipt.phone} onChange={(event) => setReceipt({ ...receipt, phone: event.target.value })} disabled={busy} /></div>
        <div className="wide"><label htmlFor="hs-rfooter">{t('Line at the bottom')}</label>
          <input id="hs-rfooter" maxLength={200} value={receipt.footer} placeholder={t('e.g. Thank you. Keep this receipt for your records.')}
            onChange={(event) => setReceipt({ ...receipt, footer: event.target.value })} disabled={busy} /></div>
      </div>
      <ReceiptHeader receipt={receipt} />
    </section>

    <section className="card form"><h2>{t('Opening hours')}</h2>
      <p className="muted">{t('Shown at the front desk, with whether the hospital is open now (Addis Ababa time).')}</p>
      {hours === null ? <div className="actions"><button type="button" className="button" onClick={() => setHours(WEEKDAYS)} disabled={busy}>{t('Set opening hours')}</button></div>
        : <>
          <div className="hours-grid">{hours.map((d, i) => <div key={DAYS[i]} className="hours-row" data-testid="hours-row">
            <label className="check"><input type="checkbox" checked={d.open} disabled={busy}
              onChange={(event) => setDay(i, event.target.checked ? { open: true, opens: d.opens ?? '08:00', closes: d.closes ?? '17:00' } : { open: false })} />
              {t(String(DAYS[i]))}</label>
            {d.open ? <span className="hours-times">
              <input type="time" aria-label={t('{0} opens', { 0: String(DAYS[i]) })} value={d.opens ?? ''} onChange={(event) => setDay(i, { opens: event.target.value })} disabled={busy} />
              <span>{t('to')}</span>
              <input type="time" aria-label={t('{0} closes', { 0: String(DAYS[i]) })} value={d.closes === '24:00' ? '23:59' : d.closes ?? ''}
                onChange={(event) => setDay(i, { closes: event.target.value === '23:59' ? '24:00' : event.target.value })} disabled={busy} />
              <button type="button" className="link-button" onClick={() => setDay(i, { opens: '00:00', closes: '24:00' })} disabled={busy}>{t('24 hours')}</button>
            </span> : <span className="muted">{t('Closed')}</span>}
          </div>)}</div>
          <div className="actions"><button type="button" className="link-button" onClick={() => setHours(null)} disabled={busy}>{t('Don\'t show opening hours')}</button></div>
        </>}
    </section>

    {error && <div className="banner error" role="alert">{error}</div>}
    <div className="actions sticky-actions">
      <button className="button primary" disabled={busy || departments.length === 0}>{busy ? t('Saving…') : t('Save settings')}</button>
      <span className="muted">{t('Last changed')}{' '}{shortDate(settings.updatedAt)} {time(settings.updatedAt)}</span>
    </div>
  </form>;
}

export function ReceiptHeader({ receipt }: { receipt: { name: string | null; address: string | null; phone: string | null; tin: string | null } }) {
  if (!receipt.name && !receipt.address && !receipt.phone && !receipt.tin) return null;
  return <div className="receipt-header" data-testid="receipt-header">
    {receipt.name && <strong>{receipt.name}</strong>}
    {(receipt.address || receipt.phone) && <span>{[receipt.address, receipt.phone].filter(Boolean).join(' · ')}</span>}
    {receipt.tin && <span>{t('TIN')}{' '}{receipt.tin}</span>}
  </div>;
}

function PriceList({ organizationId, settings, changed, notify }: { organizationId: string; settings: Settings; changed: () => void;
  notify: (text: string) => void }) {
  const [editing, setEditing] = useState<PriceItem | 'new' | null>(null);
  const [filter, setFilter] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const run = async (work: () => Promise<void>, done: string) => {
    setBusy(true); setError('');
    try { await work(); setEditing(null); changed(); notify(done); } catch (failure) { setError(errorText(failure)); }
    finally { setBusy(false); }
  };
  const submit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const f = new FormData(event.currentTarget);
    const name = String(f.get('name')).trim(), amount = String(f.get('amount')), department = (String(f.get('department')) || null) as Department | null;
    void run(() => editing === 'new' ? settingsApi.addPrice(organizationId, name, amount, department)
      : settingsApi.changePrice(organizationId, (editing as PriceItem).id, name, amount, department), t('{0} saved.', { 0: String(name) }));
  };
  const shown = settings.prices.filter((p) => !filter || p.name.toLowerCase().includes(filter.toLowerCase()));
  const form = (item: PriceItem | null) => <form className="form" onSubmit={submit} data-testid="price-form">
    <div className="two-col">
      <div className="wide"><label htmlFor="pr-name">{t('Service')}</label>
        <input id="pr-name" name="name" required maxLength={120} defaultValue={item?.name ?? ''} placeholder={t('e.g. Consultation, general OPD')} disabled={busy} /></div>
      <div><label htmlFor="pr-amount">{t('Price (ETB)')}</label>
        <input id="pr-amount" name="amount" type="number" min="0.01" max="1000000" step="0.01" required defaultValue={item?.amountEtb ?? ''} disabled={busy} /></div>
      <div><label htmlFor="pr-department">{t('Department (optional)')}</label>
        <select id="pr-department" name="department" defaultValue={item?.department ?? ''} disabled={busy}>
          <option value="">{t('Any department')}</option>
          {DEPARTMENTS.map((d) => <option key={d.id} value={d.id}>{t(String(d.label))}</option>)}</select></div>
    </div>
    <div className="actions"><button className="button primary" disabled={busy}>{item ? t('Save') : t('Add to price list')}</button>
      <button type="button" className="button" onClick={() => setEditing(null)} disabled={busy}>{t('Cancel')}</button></div>
  </form>;
  return <section className="card list-card" data-testid="price-list">
    <div className="card-head pad"><h2>{t('Price list')}</h2><span className="count">{settings.prices.length}</span>
      {editing === null && <button className="button small push" onClick={() => setEditing('new')}>{t('Add a service')}</button>}</div>
    <p className="muted pad">{t('The front desk picks from this list when it makes a bill; the name and price are copied onto the bill, so changing a price later never changes old bills.')}</p>
    {error && <div className="banner error pad" role="alert">{error}</div>}
    {editing === 'new' && <div className="pad pad-bottom">{form(null)}</div>}
    {settings.prices.length > 8 && <div className="pad"><input className="filter-input" aria-label={t('Find a service')} placeholder={t('Find a service')}
      value={filter} onChange={(event) => setFilter(event.target.value)} /></div>}
    {settings.prices.length === 0 ? <p className="muted pad pad-bottom">{t('No services yet. Add the ones the front desk bills most, like the card fee and consultations.')}</p>
      : <ul className="rows">{shown.map((p) => <li key={p.id} data-testid="price-item">
        {editing !== 'new' && editing?.id === p.id ? <div className="grow">{form(p)}</div> : <>
          <span><strong>{p.name}</strong><span className="muted">{p.department ? departmentLabel(p.department) : t('Any department')}</span></span>
          <span className="row-end"><strong>{birr.format(p.amountEtb)}</strong>
            <button className="button small" onClick={() => setEditing(p)} disabled={busy}>{t('Change')}</button>
            <button className="button small danger" disabled={busy} onClick={() => {
              if (window.confirm(`Remove ${p.name} from the price list? Old bills keep their price.`)) void run(() => settingsApi.removePrice(organizationId, p.id), t('{0} removed.', { 0: String(p.name) }));
            }}>{t('Remove')}</button></span>
        </>}
      </li>)}</ul>}
  </section>;
}
