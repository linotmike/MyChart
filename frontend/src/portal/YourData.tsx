import { FormEvent, useEffect, useState } from 'react';
import { RecordRequestView, careApi, recordRequestApi, type Session } from '../api';
import { portalApi, type PatientSummary } from './portalApi';
import { ConfirmButton, Loading, dateOnly, errorText, shortDate, time } from './PatientPortal';
import { t } from '../i18n';

// A patient's rights over their own data: download everything MyChart holds about them, ask their doctor to correct
// something, or close their MyChart account. The download is built here from what the patient can already see.

const AREAS = ['Personal information', 'Allergies', 'Conditions', 'Medications', 'Test results', 'Visits', 'Bills', 'Something else'];
const STATUS: Record<string, string> = { OPEN: 'Waiting for an answer', DONE: 'Done', DECLINED: 'Not changed', WITHDRAWN: 'Withdrawn' };

type Collected = Record<string, unknown>;

async function collect(patient: PatientSummary): Promise<{ data: Collected; missing: string[] }> {
  const s = new AbortController().signal;
  const id = patient.id;
  const parts: [string, () => Promise<unknown>][] = [
    ['conditions', () => portalApi.conditions(id, s)],
    ['allergies', () => portalApi.allergies(id, s)],
    ['medications', () => portalApi.medications(id, s)],
    ['testResults', () => portalApi.results(id, s)],
    ['visits', async () => {
      const all: unknown[] = [];
      for (let page = 0; page < 50; page++) {
        const next = await careApi.encounters(id, page, s);
        all.push(...next.content);
        if (page + 1 >= next.totalPages) break;
      }
      return all;
    }],
    ['appointments', () => careApi.appointments(id, s)],
    ['bills', () => portalApi.bills(id, s)],
    ['payments', () => portalApi.payments(id, s)],
    ['refillRequests', () => portalApi.refillRequests(id, s)],
    ['messages', async () => {
      const threads = (await portalApi.threads(s)).filter((t) => t.patientId === id);
      return Promise.all(threads.map((t) => portalApi.thread(t.id, s)));
    }],
    ['careTeam', () => careApi.patientProviders(id, s)],
    ['familyAccess', () => portalApi.proxies(id, s)],
    ['textMessages', () => portalApi.texts(id, s)],
    ['whoViewedMyRecord', () => portalApi.accessLog(id, s)],
    ['requestsAboutMyData', () => recordRequestApi.mine(id, s)],
  ];
  const settled = await Promise.allSettled(parts.map(([, load]) => load()));
  const data: Collected = {
    exportedAt: new Date().toISOString(),
    exportedFrom: 'MyChart Ethiopia',
    patient: { givenName: patient.givenName, familyName: patient.familyName, dateOfBirth: patient.dateOfBirth,
      nationalId: patient.nationalId, phoneNumber: patient.phoneNumber, preferredLanguage: patient.preferredLanguage ?? 'en',
      textAlerts: patient.smsOptIn ?? false },
  };
  const missing: string[] = [];
  settled.forEach((result, i) => {
    const name = parts[i]![0];
    if (result.status === 'fulfilled') data[name] = result.value; else missing.push(name);
  });
  return { data, missing };
}

function download(name: string, type: string, content: string) {
  const url = URL.createObjectURL(new Blob([content], { type }));
  const link = document.createElement('a');
  link.href = url; link.download = name; document.body.appendChild(link); link.click(); link.remove();
  window.setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

const escape = (value: unknown) => String(value ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]!);
const LABELS: Record<string, string> = {
  conditions: 'Conditions', allergies: 'Allergies', medications: 'Medications', testResults: 'Test results', visits: 'Visits',
  appointments: 'Appointments', bills: 'Bills', payments: 'Payments', refillRequests: 'Refill requests', messages: 'Messages',
  careTeam: 'Care team', familyAccess: 'Family access', textMessages: 'Text messages', whoViewedMyRecord: 'Who viewed my record',
  requestsAboutMyData: 'Requests about my data',
};

/** A plain, printable page: each section a table of the fields it has. Nested values are shown as text. */
function readable(data: Collected): string {
  const p = data.patient as Record<string, unknown>;
  const cell = (v: unknown) => v === null || v === undefined ? '' : typeof v === 'object' ? JSON.stringify(v) : String(v);
  const table = (rows: Record<string, unknown>[]) => {
    if (rows.length === 0) return '<p>None.</p>';
    const columns = [...new Set(rows.flatMap((r) => Object.keys(r)))].filter((c) => !/^id$|Id$/.test(c));
    return `<table><thead><tr>${columns.map((c) => `<th>${escape(c)}</th>`).join('')}</tr></thead><tbody>${
      rows.map((r) => `<tr>${columns.map((c) => `<td>${escape(cell(r[c]))}</td>`).join('')}</tr>`).join('')}</tbody></table>`;
  };
  const sections = Object.keys(LABELS).filter((k) => k in data).map((k) => {
    const value = data[k];
    const rows = Array.isArray(value) ? value as Record<string, unknown>[] : [];
    return `<h2>${LABELS[k]}</h2>${table(rows)}`;
  }).join('');
  return `<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>My MyChart record</title>
<style>body{font:14px/1.45 system-ui,sans-serif;margin:24px;color:#1d2733}h1{font-size:22px}h2{font-size:17px;margin-top:28px;border-bottom:2px solid #0b5d63}
table{border-collapse:collapse;width:100%;margin-top:8px}th,td{border:1px solid #dde3e8;padding:4px 6px;text-align:left;vertical-align:top;font-size:12px;word-break:break-word}
th{background:#e6f2f2}</style></head><body>
<h1>MyChart Ethiopia record of ${escape(p.givenName)} ${escape(p.familyName)}</h1>
<p>Born ${escape(p.dateOfBirth)} · Phone ${escape(p.phoneNumber ?? 'not added')} · Exported ${escape(data.exportedAt)}</p>
<p>This copy shows what you can see in MyChart. Hospitals that keep their own records may hold more; ask them for a copy.</p>
${sections}</body></html>`;
}

export function YourData({ patient, session, notify }: { patient: PatientSummary; session: Session; notify: (text: string) => void }) {
  const [requests, setRequests] = useState<RecordRequestView[] | null>(null);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [missing, setMissing] = useState<string[]>([]);
  useEffect(() => {
    const controller = new AbortController();
    recordRequestApi.mine(patient.id, controller.signal).then(setRequests)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [patient.id, version]);

  const run = async (work: () => Promise<unknown>, done: string) => {
    setBusy(true); setError('');
    try { await work(); notify(done); setVersion((v) => v + 1); return true; }
    catch (failure) { setError(errorText(failure)); return false; } finally { setBusy(false); }
  };
  const exportAs = (kind: 'json' | 'html') => run(async () => {
    const { data, missing: gaps } = await collect(patient);
    setMissing(gaps);
    const stamp = new Date().toISOString().slice(0, 10);
    const base = `mychart-record-${patient.givenName}-${patient.familyName}-${stamp}`.toLowerCase().replace(/[^a-z0-9-]+/g, '-');
    if (kind === 'json') download(`${base}.json`, 'application/json', JSON.stringify(data, null, 2));
    else download(`${base}.html`, 'text/html', readable(data));
    await recordRequestApi.exported(patient.id).catch(() => undefined);
  }, t('Your record was downloaded.'));

  const ask = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const form = event.currentTarget;
    const f = new FormData(form);
    if (await run(() => recordRequestApi.ask(patient.id, 'CORRECTION', String(f.get('area')), String(f.get('details')).trim()),
      t('Your request was sent to your doctor.'))) form.reset();
  };
  const closing = requests?.find((r) => r.kind === 'CLOSE_ACCOUNT' && r.status === 'OPEN');

  return <div className="stack" data-testid="your-data">
    <p className="lead">{t('Your health information belongs to you. Here you can take a copy of it, ask for a mistake to be fixed, or close your MyChart account.')}</p>
    {error && <div className="banner error" role="alert">{error}</div>}

    <section className="card"><h2>{t('Download your record')}</h2>
      <p className="muted">{t('Everything you can see in MyChart: conditions, allergies, medications, test results, visits, appointments, bills and payments, messages, your care team, family access, text messages and who viewed your record.')}</p>
      <div className="actions">
        <button className="button primary" disabled={busy} onClick={() => void exportAs('html')} data-testid="download-readable">{t('Download a copy to read or print')}</button>
        <button className="button" disabled={busy} onClick={() => void exportAs('json')} data-testid="download-json">{t('Download as a data file (JSON)')}</button>
      </div>
      <p className="hint">{t('The data file is for moving your record to another service. Keep both copies somewhere private: anyone who has the file can read your health information.')}</p>
      {missing.length > 0 && <p className="warn-text">{t('Some parts couldn\'t be included this time:')}{' '}{missing.join(', ')}{t('. Try again later.')}</p>}
    </section>

    <section className="card"><h2>{t('Ask for a correction')}</h2>
      <p className="muted">{t('If something in your record is wrong, tell your doctor. They check it, fix it if it\'s wrong, and answer you here. If you don\'t have a primary doctor in MyChart, MyChart Ethiopia answers.')}</p>
      <form className="form" onSubmit={(event) => void ask(event)} data-testid="correction-form">
        <label htmlFor="rr-area">{t('What it\'s about')}</label>
        <select id="rr-area" name="area" required defaultValue="" disabled={busy}>
          <option value="" disabled>{t('Choose…')}</option>
          {AREAS.map((a) => <option key={a}>{a}</option>)}</select>
        <label htmlFor="rr-details">{t('What is wrong, and what it should say')}</label>
        <textarea id="rr-details" name="details" required minLength={10} maxLength={2000} rows={4} disabled={busy}
          placeholder={t('e.g. My allergy list says peanuts, but I am not allergic to peanuts.')} />
        <div className="actions"><button className="button primary" disabled={busy}>{t('Send to my doctor')}</button></div>
      </form>
    </section>

    <section className="card list-card"><h2 className="pad">{t('Your requests')}</h2>
      {requests === null ? <Loading /> : requests.length === 0 ? <p className="muted pad pad-bottom">{t('No requests yet.')}</p>
        : <ul className="rows">{requests.map((r) => <li key={r.id} data-testid="record-request">
          <span className="grow"><strong>{r.kind === 'CLOSE_ACCOUNT' ? t('Close my MyChart account') : t('Correction: {0}', { 0: String(r.area) })}</strong>
            <span className="muted">{shortDate(r.createdAt)} · {t(String(STATUS[r.status]))}{r.answeredBy ? ` · ${r.answeredBy}` : ''}</span>
            <span>{r.details}</span>
            {r.response && <span className="note">{r.response}</span>}</span>
          {r.status === 'OPEN' && <span className="row-end"><ConfirmButton disabled={busy} label={t('Withdraw')} confirmLabel={t('Withdraw request')}
            question={t('Withdraw this request?')} onConfirm={() => void run(() => recordRequestApi.withdraw(patient.id, r.id), t('Request withdrawn.'))} /></span>}
        </li>)}</ul>}
    </section>

    <section className="card"><h2>{t('Close your MyChart account')}</h2>
      <p className="muted">{t('Closing your account ends your sign-in to MyChart for')}{' '}{session.email}{t('. Your hospitals and doctors keep the medical records they made, as the law requires; ask them for copies. Download your record first if you want to keep it. Only the account holder can ask, not family with access.')}</p>
      {closing ? <p data-testid="close-pending">{t('You asked to close your account on')}{' '}{dateOnly(closing.createdAt.slice(0, 10))}{' '}{t('at')}{' '}{time(closing.createdAt)}{t('. MyChart Ethiopia will answer soon. You can withdraw the request above.')}</p>
        : <div className="actions"><ConfirmButton disabled={busy} label={t('Ask to close my account')} confirmLabel={t('Yes, ask to close it')}
          question={t('Ask MyChart Ethiopia to close your account? You won\'t be able to sign in once it\'s closed.')}
          onConfirm={() => void run(() => recordRequestApi.ask(patient.id, 'CLOSE_ACCOUNT', null, ''), t('Your request was sent to MyChart Ethiopia.'))} /></div>}
    </section>
  </div>;
}

/** A doctor's or MyChart administrator's list of open requests, with an answer for each. */
export function RecordRequestsInbox({ admin, notify }: { admin?: boolean; notify: (text: string) => void }) {
  const [list, setList] = useState<RecordRequestView[] | null>(null);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    (admin ? recordRequestApi.adminInbox(controller.signal) : recordRequestApi.doctorInbox(controller.signal)).then(setList)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [admin, version]);
  const answer = async (event: FormEvent<HTMLFormElement>, r: RecordRequestView) => {
    event.preventDefault();
    const f = new FormData(event.currentTarget);
    const outcome = (event.nativeEvent as SubmitEvent).submitter?.getAttribute('value') as 'DONE' | 'DECLINED';
    setBusy(true); setError('');
    try {
      await recordRequestApi.decide(r.id, outcome, String(f.get('response') ?? '').trim());
      notify(outcome === 'DONE' ? t('Answered: done.') : t('Answered: not changed.'));
      setVersion((v) => v + 1);
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  };
  if (!list) return error ? <div className="banner error" role="alert">{error}</div> : null;
  if (list.length === 0 && !admin) return null;
  return <section className="card list-card" data-testid="record-requests-inbox">
    <div className="card-head pad"><h2>{admin ? t('Patient requests') : t('Correction requests')}</h2><span className="count">{list.length}</span></div>
    <p className="muted pad">{admin ? t('Account closures, and corrections from patients without a primary doctor in MyChart.')
      : t('Your patients asked you to correct their record. Fix it in their chart first, then answer them.')}</p>
    {error && <div className="banner error pad" role="alert">{error}</div>}
    {list.length === 0 ? <p className="muted pad pad-bottom">{t('Nothing waiting.')}</p>
      : <ul className="rows">{list.map((r) => <li key={r.id} data-testid="inbox-record-request">
        <form className="form grow" onSubmit={(event) => void answer(event, r)}>
          <strong>{r.patientName} · {r.kind === 'CLOSE_ACCOUNT' ? t('Close their MyChart account') : t('Correction: {0}', { 0: String(r.area) })}</strong>
          <span className="muted">{shortDate(r.createdAt)} {time(r.createdAt)}</span>
          <p>{r.details}</p>
          <label htmlFor={`rr-response-${r.id}`}>{t('Answer to the patient')}{' '}{r.kind === 'CLOSE_ACCOUNT' ? t('(needed if you decline)') : ''}</label>
          <textarea id={`rr-response-${r.id}`} name="response" rows={2} maxLength={1000} disabled={busy}
            placeholder={r.kind === 'CLOSE_ACCOUNT' ? t('Optional when closing') : t('e.g. I removed peanuts from your allergies.')} />
          <div className="actions">
            <button className="button primary" name="outcome" value="DONE" disabled={busy}>
              {r.kind === 'CLOSE_ACCOUNT' ? t('Close the account') : t('Done: corrected')}</button>
            <button className="button" name="outcome" value="DECLINED" disabled={busy}>
              {r.kind === 'CLOSE_ACCOUNT' ? t('Decline') : t('Not changed')}</button>
          </div>
        </form>
      </li>)}</ul>}
  </section>;
}
