import { PrescriptionPanel } from './Pharmacy';
import { FormEvent, Fragment, ReactNode, useCallback, useEffect, useMemo, useState } from 'react';
import { ApiError, Appointment, Encounter, Provider, Session, Slot, careApi } from '../api';
import { YourData } from './YourData';
import { Icon, IconName, Logo } from './icons';
import {
  AccessEvent, Allergy, Bill, Condition, LabResult, Medication, PatientSummary, PaymentMethod, Proxy, ProxyRelationship, RefillRequest, TextMessage, ThreadDetail,
  ThreadSummary, portalApi, ConnectedFacility, FacilityRequest } from './portalApi';
import './portal.css';
import { dateLocale, numberLocale, t } from '../i18n';
import { LanguageSwitch } from '../i18n/LanguageSwitch';
import { TwoStepSettings } from './TwoStep';
import { SignedInSessions } from './SignedInSessions';
import { SourceTag } from './SourceTag';
import { Timeline } from './Timeline';

export const ZONE = 'Africa/Addis_Ababa';
// Formats follow the chosen language. Amharic dates use the Ethiopian calendar.
export const birr = { format: (amount: number) => new Intl.NumberFormat(numberLocale(), { style: 'currency', currency: 'ETB' }).format(amount) };
export const fmt = (iso: string, options: Intl.DateTimeFormatOptions) =>
  new Intl.DateTimeFormat(dateLocale(), { timeZone: ZONE, ...options }).format(new Date(iso));
export const longDate = (iso: string) => fmt(iso, { weekday: 'long', month: 'long', day: 'numeric', year: 'numeric' });
export const shortDate = (iso: string) => fmt(iso, { month: 'short', day: 'numeric', year: 'numeric' });
export const time = (iso: string) => fmt(iso, { hour: 'numeric', minute: '2-digit' });
export const dateOnly = (value: string) => shortDate(`${value}T12:00:00+03:00`);
export const errorText = (error: unknown) => error instanceof Error ? error.message : 'Something went wrong. Please try again.';
export const todayInAddis = () => new Intl.DateTimeFormat('en-CA', { timeZone: ZONE }).format(new Date());

type Page = 'home' | 'messages' | 'visits' | 'results' | 'medications' | 'billing' | 'health' | 'timeline' | 'profile' | 'access' | 'data';
const PAGES: { id: Page; label: string; icon: IconName; shortcut: boolean }[] = [
  { id: 'messages', label: 'Messages', icon: 'messages', shortcut: true },
  { id: 'visits', label: 'Visits', icon: 'visits', shortcut: true },
  { id: 'results', label: 'Test Results', icon: 'results', shortcut: true },
  { id: 'medications', label: 'Medications', icon: 'medications', shortcut: true },
  { id: 'billing', label: 'Billing', icon: 'billing', shortcut: true },
  { id: 'health', label: 'Health Summary', icon: 'health', shortcut: true },
  { id: 'timeline', label: 'Timeline', icon: 'health', shortcut: false },
  { id: 'profile', label: 'Personal Information', icon: 'profile', shortcut: false },
  { id: 'access', label: 'Who Viewed My Record', icon: 'shield', shortcut: false },
  { id: 'data', label: 'Your Data and Privacy', icon: 'shield', shortcut: false },
];
const isPage = (value: string): value is Page => value === 'home' || PAGES.some((page) => page.id === value);
const readHash = (): Page => { const value = location.hash.slice(1); return isPage(value) ? value : 'home'; };

interface Chart {
  appointments: Appointment[]; encounters: Encounter[]; careTeam: Provider[]; results: LabResult[];
  medications: Medication[]; allergies: Allergy[]; conditions: Condition[]; messages: ThreadSummary[]; bills: Bill[];
  refills: RefillRequest[];
}

function useChart(patientId: string | null, version: number) {
  const [result, setResult] = useState<{
    patientId: string; version: number; chart: Chart | null; error: string;
  } | null>(null);
  useEffect(() => {
    setResult((previous) => previous?.patientId === patientId ? previous : null);
    if (!patientId) return;
    const controller = new AbortController();
    const signal = controller.signal;
    Promise.all([
      careApi.appointments(patientId, signal), careApi.encounters(patientId, 0, signal),
      careApi.patientProviders(patientId, signal), portalApi.results(patientId, signal),
      portalApi.medications(patientId, signal), portalApi.allergies(patientId, signal),
      portalApi.conditions(patientId, signal), portalApi.threads(signal), portalApi.bills(patientId, signal),
      portalApi.refillRequests(patientId, signal),
    ]).then(([appointments, encounters, careTeam, results, medications, allergies, conditions, messages, bills, refills]) => {
      if (signal.aborted) return;
      // Conversations come back for every family member this account acts for; keep this patient's.
      setResult({ patientId, version, error: '', chart: {
        appointments, encounters: encounters.content, careTeam, results, medications, allergies, conditions,
        messages: messages.filter((item) => item.patientId === patientId), bills, refills,
      } });
    }).catch((failure: unknown) => {
      if (!signal.aborted) setResult({ patientId, version, chart: null, error: errorText(failure) });
    });
    return () => controller.abort();
  }, [patientId, version]);
  const current = result?.patientId === patientId ? result : null;
  return { chart: current?.chart ?? null, error: current?.version === version ? current.error : '' };
}

const initials = (patient: PatientSummary) => `${patient.givenName[0] ?? ''}${patient.familyName[0] ?? ''}`;
export const greeting = () => {
  const hour = Number(new Intl.DateTimeFormat('en-US', { timeZone: ZONE, hour: 'numeric', hour12: false }).format(new Date()));
  return t(hour < 12 ? 'Good morning' : hour < 18 ? 'Good afternoon' : 'Good evening');
};

export function PatientPortal({ session, onSignOut }: { session: Session; onSignOut: () => void }) {
  const [page, setPage] = useState<Page>(readHash);
  const [menuOpen, setMenuOpen] = useState(false);
  const [patients, setPatients] = useState<PatientSummary[] | null>(null);
  const [patientId, setPatientId] = useState<string | null>(null);
  const [version, setVersion] = useState(0);
  const [toast, setToast] = useState('');
  const [loadError, setLoadError] = useState('');
  const refresh = useCallback(() => setVersion((value) => value + 1), []);
  const notify = useCallback((text: string) => { setToast(text); window.setTimeout(() => setToast(''), 4000); }, []);

  useEffect(() => {
    const sync = () => { setPage(readHash()); setMenuOpen(false); window.scrollTo(0, 0); };
    window.addEventListener('hashchange', sync);
    return () => window.removeEventListener('hashchange', sync);
  }, []);
  useEffect(() => {
    const controller = new AbortController();
    setLoadError('');
    portalApi.patients(controller.signal).then((list) => {
      if (controller.signal.aborted) return;
      setPatients(list);
      setPatientId((current) => list.some((item) => item.id === current) ? current : list[0]?.id ?? null);
    }).catch((failure: unknown) => { if (!controller.signal.aborted) setLoadError(errorText(failure)); });
    return () => controller.abort();
  }, [version]);

  const { chart, error } = useChart(patientId, version);
  const patient = patients?.find((item) => item.id === patientId) ?? null;
  const go = (target: Page) => { location.hash = target; };

  return <div className="portal">
    <a className="skip" href="#portal-main">{t('Skip to main content')}</a>
    <header className="portal-header">
      <div className="portal-header-inner">
        <button className="menu-button" aria-label={t('Menu')} onClick={() => setMenuOpen(true)} aria-expanded={menuOpen} aria-controls="portal-menu">
          <Icon name="menu" /><span>{t('Menu')}</span>
        </button>
        <a className="portal-brand" href="#home" aria-label={t('MyChart Ethiopia home')}><Logo /><span>{t('MyChart')}{' '}<b>{t('Ethiopia')}</b></span></a>
        <div className="header-actions">
          <LanguageSwitch className="on-dark" />
          {patients && patients.length > 1 && <label className="switcher">
            <span className="sr-only">{t('Viewing record of')}</span>
            <select value={patientId ?? ''} onChange={(event) => setPatientId(event.target.value)}>
              {patients.map((item) => <option key={item.id} value={item.id}>{item.givenName} {item.familyName}</option>)}
            </select>
          </label>}
          {patient && <span className="avatar-chip" title={`${patient.givenName} ${patient.familyName}`}>{initials(patient)}</span>}
          <button className="header-link" aria-label={t('Log out')} onClick={onSignOut}><Icon name="signout" size={20} /><span>{t('Log out')}</span></button>
        </div>
      </div>
      <nav className="shortcut-bar" aria-label={t('Shortcuts')}>
        <div className="shortcut-inner">
          {PAGES.filter((item) => item.shortcut).map((item) => <a key={item.id} href={`#${item.id}`}
            className={page === item.id ? 'active' : ''} aria-current={page === item.id ? 'page' : undefined}>
            <Icon name={item.icon} size={24} /><span>{t(item.label)}</span>
            {item.id === 'messages' && chart && chart.messages.some((m) => m.unread) && <i className="dot" aria-label={t('unread')} />}
            {item.id === 'results' && chart && chart.results.some((r) => r.isNew) && <i className="dot" aria-label={t('new')} />}
          </a>)}
        </div>
      </nav>
    </header>

    {menuOpen && <div className="menu-scrim" onClick={() => setMenuOpen(false)} />}
    <aside id="portal-menu" className={`menu-drawer${menuOpen ? ' open' : ''}`} aria-hidden={!menuOpen}>
      <div className="menu-top"><strong>{t('Menu')}</strong>
        <button className="icon-button" onClick={() => setMenuOpen(false)} aria-label={t('Close menu')}><Icon name="close" /></button></div>
      <p className="menu-section">{t('Your health')}</p>
      <a href="#home"><Icon name="home" />{t('Home')}</a>
      {PAGES.slice(0, 7).map((item) => <a key={item.id} href={`#${item.id}`}><Icon name={item.icon} />{t(item.label)}</a>)}
      <p className="menu-section">{t('Account')}</p>
      {PAGES.slice(7).map((item) => <a key={item.id} href={`#${item.id}`}><Icon name={item.icon} />{t(item.label)}</a>)}
      <button className="menu-signout" onClick={onSignOut}><Icon name="signout" />{t('Log out')}</button>
    </aside>

    <main id="portal-main" className="portal-main" tabIndex={-1}>
      {(loadError || error) && <div className="banner error" role="alert">{loadError || error}
        <button className="link-button" onClick={refresh}>{t('Try again')}</button></div>}
      {patients && patients.length === 0 && <EmptyCard icon="profile" title={t('Your record is not linked yet')}
        text={t('Ask your clinic to send you an invitation link. Once you accept it, your health record appears here.')} />}
      {!patient || !chart || loadError ? (!loadError && !error && patients?.length !== 0 && <Loading />) : <Fragment key={patient.id}>
        {page === 'home' && <Home patient={patient} chart={chart} go={go} />}
        {page === 'messages' && <Messages patient={patient} messages={chart.messages} careTeam={chart.careTeam}
          refresh={refresh} notify={notify} />}
        {page === 'visits' && <Visits patient={patient} chart={chart} refresh={refresh} notify={notify} />}
        {page === 'results' && <Results patient={patient} results={chart.results} refresh={refresh} />}
        {page === 'medications' && <Medications patient={patient} medications={chart.medications} refills={chart.refills} refresh={refresh} notify={notify} />}
        {page === 'billing' && <Billing patient={patient} bills={chart.bills} refresh={refresh} notify={notify} />}
        {page === 'health' && <HealthSummary chart={chart} />}
        {page === 'timeline' && <Timeline patientId={patient.id} />}
        {page === 'profile' && <Profile patient={patient} session={session} refresh={refresh} notify={notify} />}
        {page === 'access' && <AccessLog patient={patient} />}
        {page === 'data' && <><PageTitle title={t('Your data and privacy')} icon="shield" /><YourData patient={patient} session={session} notify={notify} /></>}
      </Fragment>}
    </main>
    <footer className="portal-footer">
      <span>{t('MyChart Ethiopia')}</span><a href="#access">{t('Who viewed my record')}</a><a href="#profile">{t('Personal information')}</a>
      <span>{t('Your information is protected under Ethiopia\'s Personal Data Protection Proclamation.')}</span>
    </footer>
    {toast && <div className="toast" role="status"><Icon name="check" size={20} />{toast}</div>}
  </div>;
}

export function Loading() {
  return <div className="loading" role="status"><span className="spinner" />{t('Loading your health record…')}</div>;
}

export function EmptyCard({ icon, title, text, children }: { icon: IconName; title: string; text: string; children?: ReactNode }) {
  return <div className="card empty"><span className="empty-icon"><Icon name={icon} size={28} /></span>
    <h3>{t(title)}</h3><p>{t(text)}</p>{children}</div>;
}

/** A destructive button that asks inline ("Are you sure?") instead of a browser pop-up. */
export function ConfirmButton({ label, question, confirmLabel, onConfirm, disabled = false, className = 'button small danger' }: {
  label: string; question: string; confirmLabel: string; onConfirm: () => void; disabled?: boolean; className?: string;
}) {
  const [asking, setAsking] = useState(false);
  if (!asking) return <button type="button" className={className} disabled={disabled} onClick={() => setAsking(true)}>{t(String(label))}</button>;
  return <span className="confirm-inline" role="group" aria-label={question}>
    <span className="confirm-question">{question}</span>
    <button type="button" className="button small danger" disabled={disabled} onClick={() => { setAsking(false); onConfirm(); }}>{confirmLabel}</button>
    <button type="button" className="button small" disabled={disabled} onClick={() => setAsking(false)}>{t('Keep')}</button>
  </span>;
}

export function PageTitle({ title, icon, children, back = true }: { title: string; icon: IconName; children?: ReactNode; back?: boolean }) {
  return <div className="page-title">{back && <a className="back" href="#home" aria-label={t('Back to home')}><Icon name="back" /></a>}
    <span className="page-icon"><Icon name={icon} size={26} /></span><h1>{t(title)}</h1>{children}</div>;
}

export function DateBlock({ iso }: { iso: string }) {
  return <div className="date-block"><span>{fmt(iso, { month: 'short' }).toUpperCase()}</span>
    <strong>{fmt(iso, { day: 'numeric' })}</strong><span>{fmt(iso, { weekday: 'short' })}</span></div>;
}

function providerName(careTeam: Provider[], id: string) {
  return careTeam.find((provider) => provider.id === id)?.displayName ?? 'Your care team';
}

/* ---------------------------------- Home ---------------------------------- */

function Home({ patient, chart, go }: { patient: PatientSummary; chart: Chart; go: (page: Page) => void }) {
  const upcoming = chart.appointments.filter((a) => a.status === 'SCHEDULED' && Date.parse(a.startsAt) > Date.now())
    .sort((a, b) => a.startsAt.localeCompare(b.startsAt));
  const next = upcoming[0];
  const newResults = chart.results.filter((r) => r.isNew);
  const unread = chart.messages.filter((m) => m.unread);
  const due = chart.bills.filter((b) => b.status === 'DUE');
  const balance = due.reduce((sum, bill) => sum + bill.amountEtb, 0);
  const todo = [
    newResults.length > 0 && { icon: 'results' as IconName, text: t(newResults.length > 1 ? '{count} new test results' : '1 new test result', { count: newResults.length }),
      action: 'View results', page: 'results' as Page },
    unread.length > 0 && { icon: 'messages' as IconName, text: t(unread.length > 1 ? '{count} unread messages from your care team' : '1 unread message from your care team', { count: unread.length }),
      action: 'Read messages', page: 'messages' as Page },
    balance > 0 && { icon: 'billing' as IconName, text: t('{amount} due', { amount: birr.format(balance) }), action: 'Pay now', page: 'billing' as Page },
    chart.medications.some((m) => m.refillsLeft === 0) && { icon: 'medications' as IconName,
      text: 'A medication has no refills left', action: 'Request a refill', page: 'medications' as Page },
  ].filter((item): item is { icon: IconName; text: string; action: string; page: Page } => Boolean(item));

  return <div className="home">
    <section className="p-welcome">
      <h1>{greeting()}, {patient.givenName}</h1>
      <p>{t('Here\'s what needs your attention today.')}</p>
    </section>
    <div className="home-grid">
      <div className="home-main">
        {next ? <section className="card appointment-hero" aria-labelledby="next-visit">
          <p className="card-label" id="next-visit">{t('Upcoming visit')}</p>
          <div className="appointment-row">
            <DateBlock iso={next.startsAt} />
            <div><h2>{t('Office visit with {name}', { name: providerName(chart.careTeam, next.providerId) })}</h2>
              <p className="muted">{t('{date} at {time}', { date: longDate(next.startsAt), time: time(next.startsAt) })}</p>
              <p className="arrive"><Icon name="clock" size={18} />{t('Arrive by {time}', { time: time(new Date(Date.parse(next.startsAt) - 15 * 60e3).toISOString()) })}</p></div>
          </div>
          <div className="actions"><button className="button primary" onClick={() => go('visits')}>{t('View details')}</button>
            <button className="button" onClick={() => go('visits')}>{t('Reschedule or cancel')}</button></div>
        </section> : <section className="card appointment-hero">
          <p className="card-label">{t('Upcoming visit')}</p><h2>{t('No visits scheduled')}</h2>
          <p className="muted">{t('Book a visit with a doctor on your care team.')}</p>
          <div className="actions"><button className="button primary" onClick={() => go('visits')}>{t('Schedule an appointment')}</button></div>
        </section>}

        <section className="card" aria-labelledby="todo-title">
          <div className="card-head"><h2 id="todo-title">{t('To Do')}</h2><span className="count">{todo.length}</span></div>
          {todo.length === 0 ? <p className="all-done"><Icon name="check" />{t('You\'re all caught up.')}</p> : <ul className="todo">
            {todo.map((item) => <li key={item.text}><span className="todo-icon"><Icon name={item.icon} /></span>
              <span>{t(item.text)}</span><button className="link-button" onClick={() => go(item.page)}>{t(item.action)}<Icon name="chevron" size={18} /></button></li>)}
          </ul>}
        </section>

        {newResults[0] && <section className="card" aria-labelledby="latest-result">
          <div className="card-head"><h2 id="latest-result">{t('Latest test result')}</h2><span className="badge new">{t('New')}</span></div>
          <button className="result-teaser" onClick={() => { location.hash = 'results'; }}>
            <span><strong>{newResults[0].name}</strong><span className="muted">{t('Collected {date}', { date: shortDate(newResults[0].collectedAt) })} · {t('Ordered by {name}', { name: newResults[0].orderedBy })}</span></span>
            <Icon name="chevron" /></button>
        </section>}
      </div>

      <aside className="home-side">
        <section className="card">
          <h2>{t('Your care team')}</h2>
          {chart.careTeam.length === 0 ? <p className="muted">{t('No doctors are linked to your record yet.')}</p> :
            <ul className="team">{chart.careTeam.map((doctor) => <li key={doctor.id}>
              <span className="avatar-chip small">{doctor.displayName.replace(/^Dr\.\s*/, '').slice(0, 1)}</span>
              <span><strong>{doctor.displayName.split(' · ')[0]}</strong>
                <span className="muted">{doctor.displayName.split(' · ')[1] ?? t('Care team')}</span></span></li>)}</ul>}
          <button className="button full" onClick={() => go('messages')}><Icon name="messages" size={20} />{t('Message your care team')}</button>
        </section>
        <section className="card quiet">
          <h2><Icon name="shield" size={20} />{t('Your privacy')}</h2>
          <p className="muted">{t('You can see every time someone opens your record, including attempts that were blocked.')}</p>
          <button className="link-button" onClick={() => go('access')}>{t('See who viewed my record')}<Icon name="chevron" size={18} /></button>
        </section>
      </aside>
    </div>
  </div>;
}

/* -------------------------------- Messages -------------------------------- */

function Messages({ patient, messages, careTeam, refresh, notify }: {
  patient: PatientSummary; messages: ThreadSummary[]; careTeam: Provider[]; refresh: () => void; notify: (text: string) => void;
}) {
  const [openId, setOpenId] = useState<string | null>(null);
  const [composing, setComposing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  async function send(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    setBusy(true); setError('');
    try {
      const thread = await portalApi.startThread({ patientId: patient.id, providerId: String(form.get('to')), subject: String(form.get('subject')).trim(),
        body: String(form.get('body')).trim() });
      setComposing(false); setOpenId(thread.id); notify(t('Message sent.')); refresh();
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }

  return <div>
    <PageTitle title={t('Messages')} icon="messages">
      <button className="button primary push" onClick={() => { setComposing(true); setOpenId(null); }} disabled={careTeam.length === 0}>
        <Icon name="plus" size={20} />{t('Send a message')}</button>
    </PageTitle>
    <div className="split">
      <ThreadList threads={messages.filter((item) => item.patientId === patient.id)} openId={openId} side="patient" onOpen={(id) => { setOpenId(id); setComposing(false); }} />
      <section className="card reader">
        {composing ? <form className="form" onSubmit={(event) => void send(event)}>
          <h2>{t('New message')}</h2>
          <p className="muted">{t('Replies usually come within 2 business days. For emergencies call 907.')}</p>
          <label htmlFor="msg-to">{t('To')}</label>
          <select id="msg-to" name="to" required disabled={busy}>
            {careTeam.map((d) => <option key={d.id} value={d.id}>{d.displayName}</option>)}
          </select>
          <label htmlFor="msg-subject">{t('Subject')}</label><input id="msg-subject" name="subject" maxLength={120} required disabled={busy} />
          <label htmlFor="msg-body">{t('Message')}</label><textarea id="msg-body" name="body" rows={7} maxLength={4000} required disabled={busy} />
          {error && <p className="field-error" role="alert">{error}</p>}
          <div className="actions"><button className="button primary" disabled={busy}>{busy ? t('Sending…') : t('Send')}</button>
            <button type="button" className="button" onClick={() => setComposing(false)}>{t('Cancel')}</button></div>
        </form> : openId ? <Conversation key={openId} threadId={openId} side="patient" onChange={refresh} />
          : <div className="reader-empty"><Icon name="messages" size={36} /><p>{t(messages.length ? 'Select a conversation to read it.'
            : careTeam.length ? 'Send a message to anyone on your care team.' : 'Once a doctor has your record, you can message them here.')}</p></div>}
      </section>
    </div>
  </div>;
}

/** The list of conversations, shared by the patient and clinic screens. */
export function ThreadList({ threads, openId, side, onOpen }: {
  threads: ThreadSummary[]; openId: string | null; side: 'patient' | 'provider'; onOpen: (id: string) => void;
}) {
  return <section className="card list-card" aria-label={t('Conversations')}>
    {threads.length === 0 ? <p className="muted pad">{t('No messages yet.')}</p> : <ul className="inbox">
      {threads.map((item) => <li key={item.id}><button className={`${item.unread && item.id !== openId ? 'unread' : ''}${item.id === openId ? ' selected' : ''}`}
        onClick={() => onOpen(item.id)}>
        <span className="inbox-from">{item.unread && item.id !== openId && <i className="dot inline" aria-label={t('unread')} />}
          {side === 'patient' ? item.providerName : item.patientName}<time>{shortDate(item.lastMessageAt)}</time></span>
        <span className="inbox-subject">{item.subject}</span><span className="inbox-preview">{item.preview}</span></button></li>)}
    </ul>}
  </section>;
}

/** One conversation: every message in order, and a reply box while the conversation is open. */
export function Conversation({ threadId, side, onChange }: { threadId: string; side: 'patient' | 'provider'; onChange: () => void }) {
  const [thread, setThread] = useState<ThreadDetail | null>(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    portalApi.thread(threadId, controller.signal).then((found) => { setThread(found); onChange(); })
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [threadId]);

  async function reply(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const body = String(new FormData(form).get('body')).trim();
    if (!body) return;
    setBusy(true); setError('');
    try { setThread(await portalApi.reply(threadId, body)); form.reset(); onChange(); }
    catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }

  if (error && !thread) return <p className="banner error" role="alert">{error}</p>;
  if (!thread) return <Loading />;
  const mine = (fromPatient: boolean) => (side === 'patient') === fromPatient;
  return <article className="conversation">
    <h2>{thread.subject}</h2>
    <p className="muted">{t('With {name}', { name: side === 'patient' ? thread.providerName : thread.patientName })}</p>
    <ol className="bubbles">
      {thread.messages.map((m) => <li key={m.id} className={mine(m.fromPatient) ? 'mine' : 'theirs'}>
        <span className="bubble-meta">{mine(m.fromPatient) ? t('You') : m.senderName} · {t('{date} at {time}', { date: shortDate(m.sentAt), time: time(m.sentAt) })}</span>
        <p className="message-body">{m.body}</p>
      </li>)}
    </ol>
    {thread.canReply ? <form className="form reply" onSubmit={(event) => void reply(event)}>
      <label htmlFor="reply-body">{t('Reply')}</label>
      <textarea id="reply-body" name="body" rows={4} maxLength={4000} required disabled={busy} />
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions"><button className="button primary" disabled={busy}>{busy ? t('Sending…') : t('Send reply')}</button></div>
    </form> : <p className="muted">{t('This conversation is closed because the provider no longer has access to the record.')}</p>}
  </article>;
}

/* --------------------------------- Visits --------------------------------- */

function Visits({ patient, chart, refresh, notify }: {
  patient: PatientSummary; chart: Chart; refresh: () => void; notify: (text: string) => void;
}) {
  const [tab, setTab] = useState<'upcoming' | 'past'>('upcoming');
  const [scheduling, setScheduling] = useState(false);
  const [rescheduling, setRescheduling] = useState<Appointment | null>(null);
  const [busy, setBusy] = useState(false);
  const [requests, setRequests] = useState<FacilityRequest[]>([]);
  const [requestsVersion, setRequestsVersion] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    portalApi.facilityRequests(patient.id, controller.signal).then(setRequests).catch(() => setRequests([]));
    return () => controller.abort();
  }, [patient.id, requestsVersion]);
  const cancelAsked = (a: Appointment) => requests.some((r) => r.kind === 'APPOINTMENT_CANCEL' && r.appointmentId === a.id
    && ['REQUESTED', 'ACCEPTED', 'IN_PROGRESS'].includes(r.status));
  async function askToCancel(appointment: Appointment) {
    setBusy(true);
    try {
      await portalApi.requestCancellation(patient.id, appointment.id, '');
      notify(t('Your request was sent to {name}. They will confirm.', { name: appointment.source ?? '' }));
      setRequestsVersion((v) => v + 1);
    } catch (failure) { notify(errorText(failure)); } finally { setBusy(false); }
  }
  const upcoming = chart.appointments.filter((a) => a.status === 'SCHEDULED' && Date.parse(a.startsAt) > Date.now())
    .sort((a, b) => a.startsAt.localeCompare(b.startsAt));
  const past = [...chart.encounters].sort((a, b) => b.encounterAt.localeCompare(a.encounterAt));

  async function cancel(appointment: Appointment) {
    setBusy(true);
    try { await careApi.cancel(patient.id, appointment.id); notify(t('Your appointment was canceled.')); refresh(); }
    catch (failure) { notify(errorText(failure)); } finally { setBusy(false); }
  }

  if (scheduling || rescheduling) {
    return <Scheduler patient={patient} existing={rescheduling} onDone={(text) => {
      setScheduling(false); setRescheduling(null); if (text) { notify(text); refresh(); }
    }} />;
  }
  return <div>
    <PageTitle title={t('Visits')} icon="visits">
      <button className="button primary push" onClick={() => setScheduling(true)}><Icon name="plus" size={20} />{t('Schedule an appointment')}</button>
    </PageTitle>
    <div className="tabs" role="tablist">
      <button role="tab" aria-selected={tab === 'upcoming'} onClick={() => setTab('upcoming')}>{t('Upcoming')} ({upcoming.length})</button>
      <button role="tab" aria-selected={tab === 'past'} onClick={() => setTab('past')}>{t('Past visits')} ({past.length})</button>
    </div>
    {tab === 'upcoming' ? (upcoming.length === 0
      ? <EmptyCard icon="visits" title={t('No upcoming visits')} text={t('When you book a visit, it appears here with the time to arrive.')}>
        <button className="button primary" onClick={() => setScheduling(true)}>{t('Schedule an appointment')}</button></EmptyCard>
      : <div className="stack">{upcoming.map((a) => <section key={a.id} className="card visit">
        <DateBlock iso={a.startsAt} />
        <div className="visit-body"><h2>{t('Office visit')}</h2>
          <p><strong>{time(a.startsAt)}</strong> · {a.providerName && !chart.careTeam.some((p) => p.id === a.providerId) ? a.providerName : providerName(chart.careTeam, a.providerId)}<SourceTag source={a.source} /></p>
          <p className="arrive"><Icon name="clock" size={18} />{t('Arrive 15 minutes early and bring your Fayda ID card.')}</p></div>
        {a.source ? <div className="visit-actions">{cancelAsked(a) ? <span className="badge warn">{t('Cancellation requested')}</span>
          : <ConfirmButton className="button" disabled={busy || a.cancellationAllowed === false} label={t('Ask to cancel')} confirmLabel={t('Send request')}
            question={t('Ask {name} to cancel your visit on {date}?', { name: a.source, date: longDate(a.startsAt) })} onConfirm={() => void askToCancel(a)} />}</div>
        : <div className="visit-actions"><button className="button" disabled={busy} onClick={() => setRescheduling(a)}>{t('Reschedule')}</button>
          <ConfirmButton className="button danger" disabled={busy} label={t('Cancel')} confirmLabel={t('Cancel visit')}
            question={t('Cancel your visit on {date} at {time}?', { date: longDate(a.startsAt), time: time(a.startsAt) })} onConfirm={() => void cancel(a)} /></div>}
      </section>)}</div>)
      : (past.length === 0 ? <EmptyCard icon="visits" title={t('No past visits')} text={t('Visits your doctor records appear here.')} />
        : <section className="card"><ul className="rows">{past.map((e) => <li key={e.id}>
          <span><strong>{e.visitType}</strong><span className="muted">{longDate(e.encounterAt)}</span></span>
          <span className={`badge ${e.status === 'COMPLETED' ? 'ok' : ''}`}>{e.status === 'COMPLETED' ? t('Completed') : e.status.replace('_', ' ').toLowerCase()}</span>
        </li>)}</ul></section>)}
    <FacilityVisits patient={patient} requests={requests} notify={notify} onSent={() => setRequestsVersion((v) => v + 1)} />
  </div>;
}

const REQUEST_STATUS: Record<FacilityRequest['status'], { label: string; tone: string }> = {
  REQUESTED: { label: 'Sent', tone: 'warn' }, ACCEPTED: { label: 'Accepted', tone: 'ok' }, IN_PROGRESS: { label: 'In progress', tone: 'warn' },
  COMPLETED: { label: 'Done', tone: 'ok' }, REJECTED: { label: 'Declined', tone: 'danger' }, CANCELLED: { label: 'Closed', tone: '' },
};

/** Visits at hospitals that keep their own records: ask them for a visit, and see their answers. */
function FacilityVisits({ patient, requests, notify, onSent }: {
  patient: PatientSummary; requests: FacilityRequest[]; notify: (text: string) => void; onSent: () => void;
}) {
  const [facilities, setFacilities] = useState<ConnectedFacility[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    portalApi.connectedFacilities(patient.id, controller.signal).then(setFacilities).catch(() => setFacilities([]));
    return () => controller.abort();
  }, [patient.id]);
  const visitRequests = requests.filter((r) => r.kind !== 'REFILL');
  if (facilities.length === 0 && visitRequests.length === 0) return null;
  async function send(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget; const f = new FormData(form);
    const facility = facilities.find((x) => x.id === String(f.get('facility')));
    setBusy(true); setError('');
    try {
      await portalApi.requestVisit(patient.id, String(f.get('facility')), String(f.get('details')).trim());
      notify(t('Your request was sent to {name}. They will confirm.', { name: facility?.name ?? '' })); form.reset(); onSent();
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }
  return <section className="card" data-testid="facility-visits">
    <h2>{t('Visits at other hospitals')}</h2>
    {facilities.length > 0 && <>
      <p className="muted">{t('These hospitals book visits in their own system. Ask for one here and they will confirm the time.')}</p>
      <form className="form" onSubmit={(event) => void send(event)}>
        <label htmlFor="fv-facility">{t('Hospital or clinic')}</label>
        <select id="fv-facility" name="facility" disabled={busy}>{facilities.map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}</select>
        <label htmlFor="fv-details">{t('What is the visit for, and when suits you?')}</label>
        <textarea id="fv-details" name="details" required maxLength={1000} rows={3} disabled={busy}
          placeholder={t('e.g. Follow-up for blood pressure. Weekday mornings are best.')} />
        {error && <p className="field-error" role="alert">{error}</p>}
        <div className="actions"><button className="button primary" disabled={busy}>{t('Send request')}</button></div>
      </form></>}
    {visitRequests.length > 0 && <ul className="rows">{visitRequests.map((r) => <li key={r.id}>
      <span><strong>{t(r.kind === 'APPOINTMENT_CANCEL' ? 'Cancellation request' : 'Visit request')} · {r.facility}</strong>
        <span className="muted">{t('Sent {date}', { date: shortDate(r.createdAt) })}{r.details ? ` · ${r.details}` : ''}</span>
        {r.responseNote && <span className="muted">{t('Answer: {note}', { note: r.responseNote })}</span>}</span>
      <span className={`badge ${REQUEST_STATUS[r.status].tone}`}>{t(REQUEST_STATUS[r.status].label)}</span>
    </li>)}</ul>}
  </section>;
}

function Scheduler({ patient, existing, onDone }: {
  patient: PatientSummary; existing: Appointment | null; onDone: (message?: string) => void;
}) {
  const [doctors, setDoctors] = useState<Provider[] | null>(null);
  const [doctor, setDoctor] = useState(existing?.providerId ?? '');
  const [date, setDate] = useState(todayInAddis());
  const [slots, setSlots] = useState<Slot[] | null>(null);
  const [slot, setSlot] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    const controller = new AbortController();
    careApi.bookingProviders(patient.id, controller.signal).then((list) => {
      setDoctors(list); setDoctor((current) => current || list[0]?.id || '');
    }).catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [patient.id]);
  useEffect(() => {
    if (!doctor || !date) return;
    const controller = new AbortController();
    setSlots(null); setSlot('');
    careApi.slots(doctor, date, controller.signal).then(setSlots)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [doctor, date]);

  async function confirm() {
    setBusy(true); setError('');
    try {
      if (existing) await careApi.reschedule(patient.id, existing.id, slot);
      else await careApi.book(patient.id, doctor, slot);
      onDone(existing ? 'Your appointment was rescheduled.' : 'Your appointment is booked.');
    } catch (failure) {
      setError(failure instanceof ApiError && failure.status === 409 ? t('That time was just taken. Please choose another.') : errorText(failure));
    } finally { setBusy(false); }
  }
  const morning = (slots ?? []).filter((s) => Number(fmt(s.startsAt, { hour: 'numeric', hour12: false })) < 12);
  const afternoon = (slots ?? []).filter((s) => !morning.includes(s));
  const steps = ['Choose a doctor', 'Pick a time', 'Confirm'];
  const step = !doctor ? 0 : !slot ? 1 : 2;

  return <div>
    <div className="page-title"><button className="back" onClick={() => onDone()} aria-label={t('Back to visits')}><Icon name="back" /></button>
      <span className="page-icon"><Icon name="visits" size={26} /></span><h1>{existing ? t('Reschedule appointment') : t('Schedule an appointment')}</h1></div>
    <ol className="stepper">{steps.map((label, index) => <li key={label} className={index <= step ? 'on' : ''}><span>{index + 1}</span>{t(String(label))}</li>)}</ol>
    <section className="card form">
      <label htmlFor="doctor">{t('Doctor')}</label>
      {doctors === null ? <p className="muted">{t('Loading your care team…')}</p> : doctors.length === 0
        ? <p className="muted">{t('No doctors are available for booking. Contact your clinic.')}</p>
        : <select id="doctor" value={doctor} disabled={Boolean(existing)} onChange={(event) => setDoctor(event.target.value)}>
          {doctors.map((d) => <option key={d.id} value={d.id}>{d.displayName}</option>)}</select>}
      <label htmlFor="visit-date">{t('Date')}</label>
      <input id="visit-date" type="date" value={date} min={todayInAddis()} onChange={(event) => setDate(event.target.value)} />
      <p className="hint">{t('Times are shown in Addis Ababa time.')}</p>
      {slots === null ? <p className="muted">{t('Finding open times…')}</p> : slots.length === 0
        ? <p className="muted">{t('No open times on this day. Try another date.')}</p>
        : <>{[['Morning', morning], ['Afternoon', afternoon]].map(([label, list]) => (list as Slot[]).length > 0 && <div key={label as string}>
          <p className="slot-label">{label as string}</p>
          <div className="slots">{(list as Slot[]).map((s) => <button key={s.startsAt} type="button"
            className={slot === s.startsAt ? 'slot selected' : 'slot'} aria-pressed={slot === s.startsAt}
            onClick={() => setSlot(s.startsAt)}>{time(s.startsAt)}</button>)}</div></div>)}</>}
      {slot && <div className="confirm-box"><Icon name="visits" />
        <span><strong>{t('{date} at {time}', { date: longDate(slot), time: time(slot) })}</strong>
          <span className="muted">{doctors?.find((d) => d.id === doctor)?.displayName}</span></span></div>}
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions"><button className="button primary" disabled={!slot || busy} onClick={() => void confirm()}>
        {busy ? t('Saving…') : existing ? t('Confirm new time') : t('Book appointment')}</button>
        <button className="button" onClick={() => onDone()}>{t('Cancel')}</button></div>
    </section>
  </div>;
}

/* --------------------------------- Results -------------------------------- */

export const flagLabel = (flag: 'H' | 'L' | 'A') => flag === 'H' ? 'High' : flag === 'L' ? 'Low' : 'Abnormal';

function Results({ patient, results, refresh }: { patient: PatientSummary; results: LabResult[]; refresh: () => void }) {
  const [openId, setOpenId] = useState<string | null>(null);
  async function openResult(result: LabResult) {
    setOpenId(result.id);
    // Opening a new result marks it as seen.
    if (result.isNew) { try { await portalApi.result(patient.id, result.id); refresh(); } catch { /* stays marked new */ } }
  }
  const sorted = useMemo(() => [...results].sort((a, b) => b.collectedAt.localeCompare(a.collectedAt)), [results]);
  const open = sorted.find((r) => r.id === openId);
  if (open) {
    return <div>
      <div className="page-title"><button className="back" onClick={() => setOpenId(null)} aria-label={t('Back to results')}><Icon name="back" /></button>
        <span className="page-icon"><Icon name="results" size={26} /></span><h1>{open.name}</h1></div>
      <section className="card">
        <p className="muted">{t('Collected {date}', { date: longDate(open.collectedAt) })} · {t('Ordered by {name}', { name: open.orderedBy })}{open.performedAt ? ` · ${open.performedAt}` : ''} · <span className={`badge ${open.status === 'FINAL' ? 'ok' : ''}`}>{open.status === 'FINAL' ? t('Final result') : t('Preliminary')}</span></p>
        {open.note && <div className="note"><strong>{t('Note from your doctor')}</strong><p>{open.note}</p></div>}
        <table className="result-table"><thead><tr><th>{t('Component')}</th><th>{t('Your value')}</th><th>{t('Standard range')}</th></tr></thead>
          <tbody>{open.components.map((c) => <tr key={c.name} className={c.flag ? 'flagged' : ''}>
            <td>{c.name}</td><td><strong>{c.value} {c.unit}</strong>{c.flag && <span className="flag">{flagLabel(c.flag)}</span>}</td>
            <td className="muted">{c.range ? `${c.range} ${c.unit}` : '—'}</td></tr>)}</tbody></table>
      </section>
    </div>;
  }
  return <div>
    <PageTitle title={t('Test Results')} icon="results" />
    {sorted.length === 0 ? <EmptyCard icon="results" title={t('No test results yet')} text={t('Lab and imaging results appear here as soon as your clinic releases them.')} />
      : <section className="card list-card"><ul className="rows clickable">{sorted.map((r) => <li key={r.id}>
        <button onClick={() => void openResult(r)}><span><strong>{r.name}</strong>
          <span className="muted">{shortDate(r.collectedAt)} · {r.orderedBy}</span><SourceTag source={r.source} /></span>
          <span className="row-end">{r.isNew && <span className="badge new">{t('New')}</span>}
            {r.components.some((c) => c.flag) && <span className="badge warn">{t('Needs review')}</span>}<Icon name="chevron" /></span></button>
      </li>)}</ul></section>}
  </div>;
}

/* ------------------------------- Medications ------------------------------ */

function Medications({ patient, medications, refills, refresh, notify }: {
  patient: PatientSummary; medications: Medication[]; refills: RefillRequest[]; refresh: () => void; notify: (text: string) => void;
}) {
  const [busyId, setBusyId] = useState<string | null>(null);
  // Newest request per medication (the list arrives newest first).
  const latest = useMemo(() => {
    const map = new Map<string, RefillRequest>();
    for (const refill of refills) if (!map.has(refill.medicationId)) map.set(refill.medicationId, refill);
    return map;
  }, [refills]);
  async function refill(medication: Medication) {
    setBusyId(medication.id);
    try {
      await portalApi.requestRefill(patient.id, medication.id);
      notify(t('Refill requested for {name}.', { name: medication.name })); refresh();
    } catch (failure) { notify(errorText(failure)); } finally { setBusyId(null); }
  }
  return <div>
    <PageTitle title={t('Medications')} icon="medications" />
    {medications.length === 0 ? <EmptyCard icon="medications" title={t('No current medications')} text={t('Medicines your doctor prescribes appear here with how to take them.')} />
      : <div className="stack">{medications.map((m) => {
        const last = latest.get(m.id);
        const pending = m.refillPending || last?.status === 'PENDING';
        return <section key={m.id} className="card med">
          <span className="med-icon"><Icon name="medications" size={26} /></span>
          <div className="med-body"><h2>{m.name} <span className="muted">{m.dose}</span><SourceTag source={m.source} /></h2>
            <p>{m.instructions}</p>
            <p className="muted">{t('Prescribed by {name}', { name: m.prescribedBy })} · {t('Started {date}', { date: dateOnly(m.startedOn) })} · {m.refillsLeft === 1 ? t('1 refill left') : t('{count} refills left', { count: m.refillsLeft })}</p>
            {last && last.status === 'APPROVED' && <p className="refill-status ok">{t('Refill approved by {name} on {date}. Pick it up at your pharmacy.', { name: last.decidedBy ?? '', date: shortDate(last.decidedAt ?? last.requestedAt) })}</p>}
            {last && last.status === 'DENIED' && <p className="refill-status denied">{t('Refill not approved by {name}: {note}', { name: last.decidedBy ?? '', note: last.decisionNote ?? '' })}</p>}
            {pending && <p className="refill-status">{m.source
              ? t('Refill requested {date}. Sent to {name}, which will answer here.', { date: shortDate(last?.requestedAt ?? new Date().toISOString()), name: m.source })
              : t('Refill requested {date}. Waiting for your doctor.', { date: shortDate(last?.requestedAt ?? new Date().toISOString()) })}</p>}</div>
          <button className="button" disabled={pending || busyId === m.id || m.refillAllowed === false} onClick={() => void refill(m)}>
            {t(pending ? 'Refill requested' : 'Request refill')}</button>
        </section>;
      })}</div>}
    {medications.length > 0 && <PrescriptionPanel patientId={patient.id} notify={notify}
      medications={medications.filter((m) => !m.source).map((m) => ({ id: m.id, name: m.name, dose: m.dose, status: m.status, prescribedBy: m.prescribedBy }))} />}
  </div>;
}

/* --------------------------------- Billing -------------------------------- */

const METHODS: { id: PaymentMethod; name: string; hint: string }[] = [
  { id: 'TELEBIRR', name: 'telebirr', hint: 'Pay from your telebirr wallet' },
  { id: 'CBE_BIRR', name: 'CBE Birr', hint: 'Commercial Bank of Ethiopia mobile money' },
  { id: 'CARD', name: 'Card or bank', hint: 'Visa, Mastercard or bank transfer' },
];

function Billing({ patient, bills, refresh, notify }: {
  patient: PatientSummary; bills: Bill[]; refresh: () => void; notify: (text: string) => void;
}) {
  const [paying, setPaying] = useState<Bill | null>(null);
  const [method, setMethod] = useState<PaymentMethod>('TELEBIRR');
  const [sandbox, setSandbox] = useState<{ bill: Bill; txRef: string } | null>(null);
  const [receipt, setReceipt] = useState<Bill | null>(null);
  const [checking, setChecking] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const due = bills.filter((b) => b.status === 'DUE');
  const balance = due.reduce((sum, b) => sum + b.amountEtb, 0);
  const pendingRefs = bills.map((b) => b.pendingTxRef).filter((ref): ref is string => !!ref).join(',');

  // Back from the payment page (or reopening Billing): ask the server, which asks the payment provider.
  useEffect(() => {
    if (!pendingRefs) return;
    let canceled = false;
    setChecking(true);
    Promise.all(pendingRefs.split(',').map((ref) => portalApi.checkPayment(ref).catch(() => null))).then((states) => {
      if (canceled) return;
      setChecking(false);
      const paid = states.filter((state) => state?.status === 'SUCCEEDED');
      if (paid.length) { notify(t('Payment received. Receipt {receipt}.', { receipt: paid.map((p) => p!.bill.receipt).join(', ') })); refresh(); }
      else if (states.some((state) => state?.status === 'FAILED')) refresh();
    });
    return () => { canceled = true; };
  }, [pendingRefs, notify, refresh]);

  async function pay() {
    if (!paying) return;
    setBusy(true); setError('');
    try {
      const started = await portalApi.startPayment(patient.id, paying.id, method);
      if (started.sandbox) { setSandbox({ bill: paying, txRef: started.txRef }); setPaying(null); setBusy(false); return; }
      window.location.assign(started.checkoutUrl);
    } catch (failure) { setError(errorText(failure)); setBusy(false); }
  }

  async function finishSandbox(success: boolean) {
    if (!sandbox) return;
    setBusy(true); setError('');
    try {
      const state = await portalApi.completeSandbox(sandbox.txRef, success);
      setSandbox(null);
      notify(state.status === 'SUCCEEDED' ? t('Payment received. Receipt {receipt}.', { receipt: state.bill.receipt ?? '' }) : t('The payment was not completed. Nothing was charged.'));
      refresh();
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }

  if (receipt) return <Receipt patient={patient} bill={receipt} back={() => setReceipt(null)} />;

  return <div>
    <PageTitle title={t('Billing')} icon="billing" />
    {checking && <p className="banner" role="status">{t('Checking your payment with the payment provider…')}</p>}
    <section className="card balance">
      <div><p className="card-label">{t('Amount due')}</p><p className="big">{birr.format(balance)}</p>
        <p className="muted">{due.length === 0 ? t('You have no bills to pay.') : t(due.length > 1 ? '{count} bills · next due {date}' : '1 bill · next due {date}', { count: due.length, date: dateOnly(due[0]!.dueDate) })}</p></div>
      {due[0] && !paying && !sandbox && <button className="button primary" disabled={due[0].paymentAllowed === false} onClick={() => setPaying(due[0]!)}>{t('Pay now')}</button>}
    </section>
    {paying && <section className="card form pay" aria-labelledby="pay-title">
      <h2 id="pay-title">{t('Pay {amount}', { amount: birr.format(paying.amountEtb) })}</h2>
      <p className="muted">{paying.description} · {paying.facility}</p>
      <fieldset><legend>{t('How would you like to pay?')}</legend>
        {METHODS.map((m) => <label key={m.id} className={`method${method === m.id ? ' selected' : ''}`}>
          <input type="radio" name="method" value={m.id} checked={method === m.id} onChange={() => setMethod(m.id)} />
          <span><strong>{t(m.name)}</strong><span className="muted">{t(m.hint)}</span></span></label>)}
      </fieldset>
      <p className="hint">{t('You\'ll finish paying on Chapa\'s secure page, then come back here. MyChart never sees your PIN or card number.')}</p>
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions"><button className="button primary" disabled={busy} onClick={() => void pay()}>
        {busy ? t('Opening the payment page…') : t('Continue to payment')}</button>
        <button className="button" disabled={busy} onClick={() => setPaying(null)}>{t('Cancel')}</button></div>
    </section>}
    {sandbox && <section className="card form pay sandbox" aria-labelledby="sandbox-title">
      <p className="badge warn">{t('Test payment')}</p>
      <h2 id="sandbox-title">{t('Test checkout: {amount}', { amount: birr.format(sandbox.bill.amountEtb) })}</h2>
      <p className="muted">{t('This server uses the payment sandbox, so no real money moves. In production this step happens on Chapa\'s page.')}</p>
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions"><button className="button primary" disabled={busy} onClick={() => void finishSandbox(true)}>{t('Approve test payment')}</button>
        <button className="button" disabled={busy} onClick={() => void finishSandbox(false)}>{t('Decline')}</button></div>
    </section>}
    {bills.length === 0 ? <EmptyCard icon="billing" title={t('No bills')} text={t('Bills from your visits appear here, and you can pay them by mobile money.')} />
      : <section className="card list-card"><h2 className="pad">{t('Statements')}</h2><ul className="rows">{bills.map((b) => <li key={b.id}>
        <span><strong>{b.description}</strong><span className="muted">{b.facility} · {t('Service date {date}', { date: dateOnly(b.serviceDate) })}
          {b.status === 'VOID' && b.voidReason ? ` · ${t('Canceled')}: ${b.voidReason}` : ''}</span></span>
        <span className="row-end"><strong className={b.status === 'VOID' ? 'struck' : ''}>{birr.format(b.amountEtb)}</strong>
          {b.status === 'PAID' ? <button className="button small" onClick={() => setReceipt(b)}>{t('Receipt {number}', { number: b.receipt ?? '' })}</button>
            : b.status === 'VOID' ? <span className="badge">{t('Canceled')}</span>
              : b.pendingTxRef ? <span className="badge warn">{t('Payment in progress')}</span>
                : <button className="button small" disabled={!!sandbox || b.paymentAllowed === false} onClick={() => { setPaying(b); setError(''); }}>{t('Pay')}</button>}</span>
      </li>)}</ul></section>}
  </div>;
}

function Receipt({ patient, bill, back }: { patient: PatientSummary; bill: Bill; back: () => void }) {
  return <div>
    <div className="page-title no-print"><button className="back" onClick={back} aria-label={t('Back to billing')}><Icon name="back" /></button>
      <span className="page-icon"><Icon name="billing" size={26} /></span><h1>{t('Receipt')}</h1>
      <button className="button push" onClick={() => window.print()}>{t('Print')}</button></div>
    <section className="card receipt">
      <div className="receipt-head"><Logo /><div><strong>{t('MyChart Ethiopia')}</strong><span className="muted">{t('Payment receipt')}</span></div></div>
      <dl>
        <dt>{t('Receipt number')}</dt><dd>{bill.receipt}</dd>
        <dt>{t('Paid on')}</dt><dd>{bill.paidAt ? t('{date} at {time}', { date: longDate(bill.paidAt), time: time(bill.paidAt) }) : '—'}</dd>
        <dt>{t('Patient')}</dt><dd>{patient.givenName} {patient.familyName}</dd>
        <dt>{t('For')}</dt><dd>{bill.description}</dd>
        <dt>{t('Provider')}</dt><dd>{bill.facility}</dd>
        <dt>{t('Service date')}</dt><dd>{dateOnly(bill.serviceDate)}</dd>
        <dt>{t('Amount paid')}</dt><dd><strong>{birr.format(bill.amountEtb)}</strong></dd>
      </dl>
    </section>
  </div>;
}

/* ----------------------------- Health summary ----------------------------- */

function HealthSummary({ chart }: { chart: Chart }) {
  return <div>
    <PageTitle title={t('Health Summary')} icon="health" />
    <p><a href="#timeline">{t('See everything in date order, from every connected facility')}</a></p>
    <div className="summary-grid">
      <section className="card"><h2>{t('Allergies')}</h2>
        {chart.allergies.length === 0 ? <p className="muted">{t('No known allergies on file.')}</p> : <ul className="rows">
          {chart.allergies.map((a) => <li key={a.id}><span><strong>{a.substance}</strong><SourceTag source={a.source} /><span className="muted">{a.reaction}</span></span>
            <span className={`badge ${a.severity === 'SEVERE' ? 'danger' : 'warn'}`}>{t(a.severity.charAt(0) + a.severity.slice(1).toLowerCase())}</span></li>)}</ul>}
      </section>
      <section className="card"><h2>{t('Health issues')}</h2>
        {chart.conditions.length === 0 ? <p className="muted">{t('No health issues on file.')}</p> : <ul className="rows">
          {chart.conditions.map((c) => <li key={c.id}><span><strong>{c.name}</strong><SourceTag source={c.source} /><span className="muted">{t('Since {date}', { date: dateOnly(c.since) })}{c.icd10Code ? ` · ${c.icd10Code}` : ''}</span></span>
            {c.status === 'RESOLVED' && <span className="badge ok">{t('Resolved')}</span>}</li>)}</ul>}
      </section>
      <section className="card"><h2>{t('Current medications')}</h2>
        {chart.medications.length === 0 ? <p className="muted">{t('No current medications.')}</p> : <ul className="rows">
          {chart.medications.map((m) => <li key={m.id}><span><strong>{m.name} {m.dose}</strong><span className="muted">{m.instructions}</span></span></li>)}</ul>}
      </section>
      <section className="card"><h2>{t('Recent visits')}</h2>
        {chart.encounters.length === 0 ? <p className="muted">{t('No visits recorded.')}</p> : <ul className="rows">
          {chart.encounters.slice(0, 4).map((e) => <li key={e.id}><span><strong>{e.visitType}</strong><span className="muted">{shortDate(e.encounterAt)}</span></span></li>)}</ul>}
      </section>
    </div>
  </div>;
}

/* --------------------------------- Profile -------------------------------- */

function Profile({ patient, session, refresh, notify }: {
  patient: PatientSummary; session: Session; refresh: () => void; notify: (text: string) => void;
}) {
  const [editing, setEditing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    setBusy(true); setError('');
    try {
      await portalApi.updateIdentifiers(patient.id, String(form.get('nationalId')), String(form.get('phone')));
      setEditing(false); notify(t('Your information was updated.')); refresh();
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }
  return <div>
    <PageTitle title={t('Personal Information')} icon="profile" />
    <section className="card">
      <div className="profile-head"><span className="avatar-chip large">{initials(patient)}</span>
        <div><h2>{patient.givenName} {patient.familyName}</h2><p className="muted">{t('Signed in as {email}', { email: session.email })}</p></div></div>
      {editing ? <form className="form" onSubmit={(event) => void save(event)}>
        <label htmlFor="fayda">{t('Fayda ID number')}</label>
        <input id="fayda" name="nationalId" inputMode="numeric" defaultValue={patient.nationalId ?? ''} placeholder={t('12 digits')} maxLength={20} disabled={busy} />
        <label htmlFor="phone">{t('Mobile phone')}</label>
        <input id="phone" name="phone" type="tel" defaultValue={patient.phoneNumber ?? ''} placeholder={t('09… or +251 9…')} maxLength={24} disabled={busy} />
        <p className="hint">{t('Changing your number turns text alerts off until you turn them on again for the new number.')}</p>
        {error && <p className="field-error" role="alert">{error}</p>}
        <div className="actions"><button className="button primary" disabled={busy}>{busy ? t('Saving…') : t('Save')}</button>
          <button type="button" className="button" onClick={() => setEditing(false)}>{t('Cancel')}</button></div>
      </form> : <dl className="details">
        <div><dt>{t('Date of birth')}</dt><dd>{dateOnly(patient.dateOfBirth)}</dd></div>
        <div><dt>{t('Fayda ID number')}</dt><dd>{patient.nationalId ? `•••• •••• ${patient.nationalId.slice(-4)}` : t('Not added')}</dd></div>
        <div><dt>{t('Mobile phone')}</dt><dd>{patient.phoneNumber ?? t('Not added')}</dd></div>
        <div className="dl-action"><button className="button" onClick={() => setEditing(true)}>{t('Edit')}</button></div>
      </dl>}
    </section>
    <TextAlerts patient={patient} refresh={refresh} notify={notify} />
    <TwoStepSettings notify={notify} />
    <SignedInSessions notify={notify} />
    <Sharing patient={patient} session={session} refresh={refresh} notify={notify} />
  </div>;
}

const RELATIONSHIPS: { id: ProxyRelationship; label: string }[] = [
  { id: 'PARENT', label: 'Parent' }, { id: 'GUARDIAN', label: 'Legal guardian' }, { id: 'SPOUSE', label: 'Spouse' },
  { id: 'CHILD', label: 'Son or daughter' }, { id: 'SIBLING', label: 'Brother or sister' }, { id: 'CAREGIVER', label: 'Caregiver' },
  { id: 'OTHER', label: 'Someone else' },
];
const relationshipLabel = (id: ProxyRelationship) => t(RELATIONSHIPS.find((r) => r.id === id)?.label ?? id);

/** Who can see this record: family members with access, and doctors. Only the patient themselves can change it. */
function Sharing({ patient, session, refresh, notify }: {
  patient: PatientSummary; session: Session; refresh: () => void; notify: (text: string) => void;
}) {
  const [proxies, setProxies] = useState<Proxy[] | null>(null);
  const [team, setTeam] = useState<Provider[]>([]);
  const [directory, setDirectory] = useState<Provider[]>([]);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController(); const s = controller.signal;
    Promise.all([portalApi.proxies(patient.id, s), careApi.patientProviders(patient.id, s), careApi.directory(s).catch(() => [] as Provider[])])
      .then(([p, t, d]) => { setProxies(p); setTeam(t); setDirectory(d); })
      .catch((failure: unknown) => { if (!s.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [patient.id, version]);
  const act = async (work: () => Promise<unknown>, text: string, after?: () => void) => {
    setBusy(true); setError('');
    try { await work(); notify(text); after?.(); setVersion((v) => v + 1); } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  };
  if (!proxies) return null;
  const mine = proxies.find((p) => p.state === 'ACTIVE' && p.email === session.email);
  const current = proxies.filter((p) => p.state === 'ACTIVE' || p.state === 'PENDING');

  if (mine) return <section className="card"><h2>{t('Family access')}</h2>
    <p>{t("You have family access to {name}'s record as their {relationship}.", { name: patient.givenName, relationship: relationshipLabel(mine.relationship).toLowerCase() })}{' '}
      {t("What you open and do here is shown in {name}'s access log.", { name: patient.givenName })}</p>
    {error && <p className="field-error" role="alert">{error}</p>}
    <div className="actions"><button className="button danger" disabled={busy}
      onClick={() => void act(() => portalApi.revokeProxy(patient.id, mine.id), 'Your family access has ended.', refresh)}>{t('Stop my access')}</button></div>
  </section>;

  return <>
    <section className="card"><h2>{t('Family access')}</h2>
      <p className="muted">{t('Let a parent, adult child or caregiver use MyChart for you from their own account: book visits, message your doctors, see results and pay bills. You can end it at any time.')}</p>
      {current.length > 0 && <ul className="rows">{current.map((p) => <li key={p.id}>
        <span><strong>{p.email}</strong><span className="muted">{relationshipLabel(p.relationship)} · {p.state === 'ACTIVE'
          ? t('Since {date}', { date: shortDate(p.acceptedAt ?? p.invitedAt) }) : t('Invited {date}, not accepted yet', { date: shortDate(p.invitedAt) })}</span></span>
        <button className="button small danger" disabled={busy}
          onClick={() => void act(() => portalApi.revokeProxy(patient.id, p.id), p.state === 'ACTIVE' ? 'Family access ended.' : 'Invitation canceled.')}>
          {p.state === 'ACTIVE' ? t('End access') : t('Cancel')}</button></li>)}</ul>}
      <form className="form" onSubmit={(event) => { event.preventDefault(); const form = event.currentTarget; const f = new FormData(form);
        void act(() => portalApi.inviteProxy(patient.id, String(f.get('email')).trim(), String(f.get('relationship')) as ProxyRelationship),
          'Invitation sent.', () => form.reset()); }}>
        <div className="two-col">
          <div><label htmlFor="proxy-email">{t('Their email')}</label><input id="proxy-email" name="email" type="email" maxLength={254} required disabled={busy} /></div>
          <div><label htmlFor="proxy-rel">{t('They are your')}</label><select id="proxy-rel" name="relationship" disabled={busy}>
            {RELATIONSHIPS.map((r) => <option key={r.id} value={r.id}>{t(r.label)}</option>)}</select></div>
        </div>
        <div className="actions"><button className="button primary" disabled={busy}>{t('Invite')}</button></div>
      </form>
    </section>
    <section className="card"><h2>{t('Doctors who can see your record')}</h2>
      <ul className="rows">{team.map((d) => <li key={d.id}><span><strong>{d.displayName}</strong></span>
        {d.id === patient.ownerProviderId ? <span className="muted">{t('Primary doctor')}</span> : <button className="button small danger" disabled={busy}
          onClick={() => void act(() => careApi.share(patient.id, d.id, true), 'Access removed.')}>{t('Remove')}</button>}</li>)}</ul>
      <form className="form" onSubmit={(event) => { event.preventDefault(); const v = String(new FormData(event.currentTarget).get('provider'));
        if (v) void act(() => careApi.share(patient.id, v), 'Your record is now shared.'); }}>
        <label htmlFor="share-doctor">{t('Share your record with another doctor')}</label>
        <select id="share-doctor" name="provider" disabled={busy}><option value="">{t('Choose a doctor')}</option>
          {directory.filter((d) => !team.some((item) => item.id === d.id)).map((d) => <option key={d.id} value={d.id}>{d.displayName}</option>)}</select>
        <div className="actions"><button className="button" disabled={busy}>{t('Share')}</button></div>
      </form>
    </section>
    {error && <p className="banner error" role="alert">{error}</p>}
  </>;
}

function TextAlerts({ patient, refresh, notify }: { patient: PatientSummary; refresh: () => void; notify: (text: string) => void }) {
  const [texts, setTexts] = useState<TextMessage[] | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const on = !!patient.smsOptIn;
  useEffect(() => {
    const controller = new AbortController();
    portalApi.texts(patient.id, controller.signal).then(setTexts).catch(() => setTexts([]));
    return () => controller.abort();
  }, [patient.id, on]);
  async function toggle() {
    setBusy(true); setError('');
    try {
      await portalApi.setSmsPreference(patient.id, !on);
      notify(on ? t('Text alerts are off.') : t('Text alerts are on. We sent a confirmation to {phone}.', { phone: patient.phoneNumber ?? '' })); refresh();
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }
  return <section className="card">
    <h2>{t('Text message alerts')}</h2>
    <div className="toggle-row">
      <div><p><strong>{t('Appointment reminders and alerts by text')}</strong></p>
        <p className="muted">{t('A reminder the day before each visit, and a short note when you have a new message, result or bill. Texts never include health details. Standard SMS rates may apply.')}</p></div>
      <button role="switch" aria-checked={on} aria-label={t('Text message alerts')} className={`switch${on ? ' on' : ''}`}
        disabled={busy || (!on && !patient.phoneNumber)} onClick={() => void toggle()}><span /></button>
    </div>
    {!patient.phoneNumber && <p className="hint">{t('Add a mobile phone number above to turn on text alerts.')}</p>}
    {patient.phoneNumber && <div className="form inline-language">
      <label htmlFor="text-language">{t('Language for texts')}</label>
      <select id="text-language" value={patient.preferredLanguage ?? 'en'} disabled={busy}
        onChange={(event) => { const value = event.target.value as 'en' | 'am';
          setBusy(true); setError('');
          portalApi.setTextLanguage(patient.id, value).then(() => { notify(t('Saved.')); refresh(); })
            .catch((failure: unknown) => setError(errorText(failure))).finally(() => setBusy(false)); }}>
        <option value="en">{t('English')}</option><option value="am" lang="am">አማርኛ</option>
      </select>
    </div>}
    {error && <p className="field-error" role="alert">{error}</p>}
    {texts && texts.length > 0 && <>
      <h3 className="sub">{t('Texts we sent you')}</h3>
      <ul className="rows">{texts.map((item) => <li key={item.id}><span><span>{item.body}</span>
        <span className="muted">{t('{date} at {time}', { date: shortDate(item.createdAt), time: time(item.createdAt) })}</span></span>
        <span className={`badge ${item.status === 'SENT' ? 'ok' : item.status === 'FAILED' ? 'warn' : ''}`}>{t(item.status === 'SENT' ? 'Sent' : item.status === 'FAILED' ? 'Not delivered' : item.status === 'CANCELLED' ? 'Canceled' : 'Sending')}</span></li>)}</ul>
    </>}
  </section>;
}

/* ------------------------------- Access log ------------------------------- */

export const ACTIONS: Record<string, string> = {
  AUDIT_SEARCH: 'Searched the access log for your record', AUDIT_EXPORT: 'Exported the access log for your record',
  FRONT_DESK_PATIENT_REGISTER: 'Registered you at the front desk', FRONT_DESK_PATIENT_LINK: 'Registered you at another hospital',
  FRONT_DESK_PATIENT_VIEW: 'Opened your details at the front desk', COUNTER_PAYMENT_RECORD: 'Recorded a payment taken at the counter',
  PHARMACY_ORDER_SEND: 'Sent a prescription to a pharmacy', PHARMACY_ORDER_CANCEL: 'Cancelled a prescription at a pharmacy',
  PHARMACY_ORDER_LIST: 'Looked at your pharmacy prescriptions', PREFERRED_PHARMACY_UPDATE: 'Changed your pharmacy',
  PHARMACY_ORDER_ACCEPT: 'A pharmacy accepted your prescription', PHARMACY_ORDER_DECLINE: 'A pharmacy declined your prescription',
  PHARMACY_ORDER_READY: 'A pharmacy prepared your medicine', PHARMACY_ORDER_DISPENSE: 'A pharmacist handed over your medicine',
  PATIENT_VIEW: 'Opened your record', PATIENT_LIST: 'Viewed patient list', PATIENT_CREATE: 'Created your record',
  PATIENT_INVITE: 'Sent you an invitation', ENCOUNTER_LIST: 'Viewed your visits', ENCOUNTER_VIEW: 'Opened a visit',
  ENCOUNTER_CREATE: 'Recorded a visit', APPOINTMENT_LIST: 'Viewed your appointments', APPOINTMENT_BOOK: 'Booked an appointment',
  APPOINTMENT_CANCEL: 'Canceled an appointment', APPOINTMENT_RESCHEDULE: 'Rescheduled an appointment',
  CARE_TEAM_VIEW: 'Viewed your care team', SHARE_GRANT: 'Shared your record with a doctor',
  SHARE_REVOKE: 'Stopped sharing your record', STAFF_ASSIGN: 'Assigned clinic staff', STAFF_UNASSIGN: 'Removed clinic staff',
  PATIENT_IDENTIFIERS_UPDATE: 'Updated your ID or phone',
  ALLERGY_LIST: 'Viewed your allergies', ALLERGY_RECORD: 'Recorded an allergy', ALLERGY_UPDATE: 'Updated an allergy',
  CONDITION_LIST: 'Viewed your health issues', CONDITION_RECORD: 'Recorded a health issue', CONDITION_UPDATE: 'Updated a health issue',
  MEDICATION_LIST: 'Viewed your medications', MEDICATION_PRESCRIBE: 'Prescribed a medication', MEDICATION_UPDATE: 'Updated a medication',
  REFILL_REQUEST: 'Requested a refill', REFILL_LIST: 'Viewed refill requests', REFILL_DECIDE: 'Answered a refill request',
  MESSAGE_READ: 'Read a message', MESSAGE_SEND: 'Sent a message',
  RESULT_LIST: 'Viewed your test results', RESULT_VIEW: 'Opened a test result', RESULT_RECORD: 'Recorded a test result',
  RESULT_RELEASE: 'Released a test result to you', RESULT_UPDATE: 'Updated a test result',
  BILL_LIST: 'Viewed your bills', BILL_CREATE: 'Created a bill', BILL_VOID: 'Canceled a bill',
  PAYMENT_START: 'Started a payment', PAYMENT_CHECK: 'Checked a payment',
  SMS_PREFERENCE_UPDATE: 'Changed text alerts', SMS_LIST: 'Viewed texts sent to you', LANGUAGE_UPDATE: 'Changed the text language',
  PROXY_LIST: 'Viewed family access', PROXY_INVITE: 'Invited a family member', PROXY_REVOKE: 'Ended family access',
};

function AccessLog({ patient }: { patient: PatientSummary }) {
  const [events, setEvents] = useState<AccessEvent[] | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    portalApi.accessLog(patient.id, controller.signal).then(setEvents)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [patient.id]);
  const blocked = events?.filter((e) => e.outcome === 'DENIED').length ?? 0;
  return <div>
    <PageTitle title={t('Who Viewed My Record')} icon="shield" />
    <p className="lead">{t('Every time someone opens or changes your record, it is logged here, including attempts that were blocked. This log cannot be edited or deleted.')}</p>
    {error && <div className="banner error" role="alert">{error}</div>}
    {events === null ? (!error && <Loading />) : events.length === 0 ? <EmptyCard icon="shield" title={t('No activity yet')} text={t('Activity on your record will appear here.')} />
      : <>{blocked > 0 && <div className="banner warn" role="note"><Icon name="shield" size={20} />{blocked}{' '}{t('blocked attempt')}{blocked > 1 ? 's' : ''}{' '}{t('to open your record. Blocked attempts did not see any of your information.')}</div>}
        <section className="card list-card"><ul className="rows">{events.map((e) => <li key={e.id}>
          <span><strong>{t(ACTIONS[e.action] ?? e.action)}</strong>
            <span className="muted">{e.actorEmail ?? t('Unknown')}{e.actorRole ? ` · ${e.actorRole.toLowerCase().replace('_', ' ')}` : ''}</span></span>
          <span className="row-end"><span className="muted">{shortDate(e.occurredAt)} · {time(e.occurredAt)}</span>
            {e.outcome === 'DENIED' ? <span className="badge danger">{t('Blocked')}</span> : <span className="badge ok">{t('Allowed')}</span>}</span>
        </li>)}</ul></section></>}
  </div>;
}
