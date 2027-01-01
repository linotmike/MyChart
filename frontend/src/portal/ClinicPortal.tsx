import { WaitingRoom } from './WaitingRoom';
import { PharmacyWorkspace, PrescriptionPanel } from './Pharmacy';
import { FrontDesk } from './FrontDesk';
import { FormEvent, useCallback, useEffect, useState } from 'react';
import {
  ApiError, Appointment, AvailabilityWindow, Encounter, Provider, ProviderApplication, Session, Slot, Staff,
  ApplicationStatus, Membership, careApi, csrfToken, onboardingApi, organizationApi, api,
  Patient, Page as ApiPage, DoctorDashboardData, DashboardAppointment,
} from '../api';
import { TwoStepSettings } from './TwoStep';
import { SignedInSessions } from './SignedInSessions';
import { SourceTag } from './SourceTag';
import { AdminFacilities } from './AdminFacilities';
import { AdminIdentity } from './AdminIdentity';
import { AdminOrganizations, MyOrganization } from './Organizations';
import { HospitalConsole } from './HospitalConsole';
import { RecordRequestsInbox } from './YourData';
import { AdminAudit } from './AdminAudit';
import { Icon, IconName, Logo } from './icons';
import {
  DateBlock, EmptyCard, Loading, PageTitle, birr, dateOnly, errorText, fmt, greeting, longDate, shortDate, time, todayInAddis,
  ConfirmButton, Conversation, ThreadList, flagLabel,
} from './PatientPortal';
import {
  Allergy, Bill, ComponentInput, Condition, LabResult, PaymentRecord, Proxy, ProxyRelationship, Medication, RefillRequest, Severity, ThreadSummary, portalApi,
} from './portalApi';
import './portal.css';
import { DoctorReviewQueue, ReviewFlagForm } from './DoctorReviewQueue';
import { Timeline } from './Timeline';
import { TestLab } from './TestLab';
import { t } from '../i18n';
import { LanguageSwitch } from '../i18n/LanguageSwitch';

// The clinic side: doctors, front-desk staff and platform administrators.

type ClinicPatient = Patient;
type Page = 'today' | 'inbox' | 'requests' | 'patients' | 'chart' | 'register' | 'schedule' | 'staff' | 'applications' | 'facilities' | 'identity' | 'organizations' | 'organization' | 'audit' | 'security' | 'frontdesk' | 'testlab' | 'pharmacy' | 'waiting';
const name = (p: ClinicPatient) => `${p.givenName} ${p.familyName}`;
const initials = (p: ClinicPatient) => `${p.givenName[0] ?? ''}${p.familyName[0] ?? ''}`;
const age = (dob: string) => {
  const birth = new Date(`${dob}T12:00:00Z`), now = new Date();
  let years = now.getUTCFullYear() - birth.getUTCFullYear();
  if (now.getUTCMonth() < birth.getUTCMonth() || (now.getUTCMonth() === birth.getUTCMonth() && now.getUTCDate() < birth.getUTCDate())) years -= 1;
  return years;
};
const masked = (id: string | null) => id ? `•••• ${id.slice(-4)}` : '—';
const DAYS = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'];
const title = (value: string) => value.charAt(0) + value.slice(1).toLowerCase();

async function csrfSend(path: string, body: unknown): Promise<Response> {
  const token = await csrfToken();
  return fetch(path, { method: 'POST', credentials: 'same-origin',
    headers: { [token.headerName]: token.token, 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
}

export function ClinicPortal({ session, onSignOut }: { session: Session; onSignOut: () => void }) {
  const isAdmin = session.roles.includes('ROLE_PLATFORM_ADMIN');
  const isProvider = session.roles.includes('ROLE_PROVIDER');
  const [page, setPage] = useState<Page>(() => {
    if (isAdmin) return 'applications';
    // Open the section an email link points to, such as #inbox.
    const linked = window.location.hash.slice(1);
    const allowed: Page[] = isProvider ? ['today', 'waiting', 'inbox', 'patients', 'schedule', 'staff', 'frontdesk', 'pharmacy'] : ['today', 'inbox', 'patients', 'schedule', 'frontdesk', 'pharmacy'];
    return (allowed as string[]).includes(linked) ? linked as Page : 'today';
  });
  const [menuOpen, setMenuOpen] = useState(false);
  const [providers, setProviders] = useState<Provider[] | null>(null);
  const [selectedProviderId, setSelectedProviderId] = useState('');
  const me = providers?.find((p) => p.id === selectedProviderId) ?? providers?.[0] ?? null;
  const [directory, setDirectory] = useState<Provider[]>([]);
  const [chartId, setChartId] = useState<string | null>(null);
  const [chartPatient, setChartPatient] = useState<ClinicPatient | null>(null);
  const [chartError, setChartError] = useState('');
  const [version, setVersion] = useState(0);
  const [toast, setToast] = useState('');
  const [error, setError] = useState('');
  const [memberships, setMemberships] = useState<Membership[]>([]);
  const refresh = useCallback(() => setVersion((v) => v + 1), []);
  const notify = useCallback((text: string) => { setToast(text); window.setTimeout(() => setToast(''), 4000); }, []);
  const go = (target: Page) => { setPage(target); setMenuOpen(false); window.scrollTo(0, 0); };
  const openChart = (id: string) => { setChartPatient(null); setChartError(''); setChartId(id); go('chart'); };

  useEffect(() => {
    if (isAdmin) return;
    const controller = new AbortController();
    const signal = controller.signal;
    Promise.all([careApi.context(signal), isProvider ? careApi.directory(signal) : Promise.resolve([])])
      .then(([context, directory]) => {
        if (signal.aborted) return;
        setProviders(context.providers); setDirectory(directory);
      }).catch((failure: unknown) => { if (!signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [isAdmin, isProvider, version]);

  // Organizations this doctor or staff member administers get their own section. Failing to load it hides the section only.
  useEffect(() => {
    if (isAdmin) return;
    const controller = new AbortController();
    organizationApi.mine(controller.signal).then(setMemberships).catch(() => setMemberships([]));
    return () => controller.abort();
  }, [isAdmin]);
  const administers = memberships.some((m) => m.role === 'ADMIN');
  const administersHospital = memberships.some((m) => m.role === 'ADMIN' && m.organizationKind !== 'PHARMACY');
  const administersKind = memberships.find((m) => m.role === 'ADMIN' && m.organizationKind !== 'PHARMACY')?.organizationKind;
  const atPharmacy = memberships.some((m) => m.role === 'PHARMACIST' || (m.role === 'ADMIN' && m.organizationKind === 'PHARMACY'));
  const atFrontDesk = memberships.some((m) => m.role === 'FRONT_DESK' || (m.role === 'ADMIN' && m.organizationKind !== 'PHARMACY'));
  // Staff who work only at a hospital front desk or a pharmacy, for no doctor, start there.
  const deskOnly = !isProvider && (atFrontDesk || atPharmacy) && providers !== null && providers.length === 0;
  useEffect(() => { if (deskOnly && page === 'today') setPage(atFrontDesk ? 'frontdesk' : 'pharmacy'); }, [deskOnly, page, atFrontDesk]);

  useEffect(() => {
    if (page !== 'chart' || !chartId) return;
    const controller = new AbortController();
    setChartPatient(null); setChartError('');
    careApi.patient(chartId, controller.signal).then((patient) => {
      if (!controller.signal.aborted) setChartPatient(patient);
    }).catch((failure: unknown) => { if (!controller.signal.aborted) setChartError(errorText(failure)); });
    return () => controller.abort();
  }, [page, chartId, version]);

  const nav: { id: Page; label: string; icon: IconName }[] = isAdmin
    ? [{ id: 'applications', label: 'Applications', icon: 'clipboard' }, { id: 'facilities', label: 'Facilities', icon: 'home' },
      { id: 'organizations', label: 'Organizations', icon: 'users' }, { id: 'identity', label: 'Duplicates', icon: 'users' },
      { id: 'requests', label: 'Patient requests', icon: 'clipboard' }, { id: 'audit', label: 'Audit log', icon: 'shield' }]
    : [{ id: 'today', label: 'Today', icon: 'today' }, { id: 'inbox', label: 'In Basket', icon: 'messages' },
      { id: 'patients', label: 'Patients', icon: 'users' },
      ...(isProvider ? [{ id: 'waiting' as Page, label: 'Waiting room', icon: 'users' as IconName }] : []),
      { id: 'schedule', label: 'Schedule', icon: 'visits' }, ...(isProvider ? [{ id: 'staff' as Page, label: 'Staff', icon: 'profile' as IconName }] : []),
      ...(administers ? [{ id: 'organization' as Page, label: administersKind === 'HOSPITAL' ? 'Hospital' : 'Organization', icon: 'home' as IconName }] : [])];
  if (isAdmin && session.testLabEnabled) nav.push({ id: 'testlab', label: 'Test Lab', icon: 'clipboard' });
  if (!isAdmin && atPharmacy) nav.unshift({ id: 'pharmacy', label: 'Prescriptions', icon: 'medications' });
  if (!isAdmin && atFrontDesk) nav.unshift({ id: 'frontdesk', label: 'Front desk', icon: 'clipboard' });
  if (!isAdmin && deskOnly) {
    const keep = nav.filter((item) => item.id === 'frontdesk' || item.id === 'pharmacy' || item.id === 'organization');
    nav.splice(0, nav.length, ...keep);
  }
  const adminOf = memberships.find((m) => m.role === 'ADMIN');
  // The badge names the kind of place: the organization the person works for, else a doctor's own clinic.
  const KIND_TAG: Record<string, string> = { HOSPITAL: 'Hospital', CLINIC: 'Clinic', HEALTH_CENTER: 'Health center',
    LABORATORY: 'Laboratory', PHARMACY: 'Pharmacy', DIAGNOSTIC_IMAGING: 'Imaging', HEALTH_SYSTEM: 'Health system' };
  const placeKind = (adminOf ?? memberships[0])?.organizationKind;
  const place = t((placeKind && KIND_TAG[placeKind]) || 'Clinic');
  const who = isAdmin ? 'Platform administrator' : isProvider ? (me?.displayName.split(' · ')[0] ?? session.email)
    : adminOf ? `${adminOf.organizationName} · ${adminOf.organizationKind === 'PHARMACY' ? 'Pharmacy manager' : 'Administrator'}`
    : deskOnly ? (atFrontDesk ? 'Front desk' : 'Pharmacy') : 'Clinic staff';

  return <div className="portal clinic">
    <a className="skip" href="#clinic-main">{t('Skip to main content')}</a>
    <header className="portal-header">
      <div className="portal-header-inner">
        <button className="menu-button" aria-label={t('Menu')} onClick={() => setMenuOpen(true)} aria-expanded={menuOpen}><Icon name="menu" /><span>{t('Menu')}</span></button>
        <button className="portal-brand as-button" onClick={() => go(isAdmin ? 'applications' : 'today')}>
          <Logo /><span>{t('MyChart')}{' '}<b>{t('Ethiopia')}</b><small className="brand-tag">{isAdmin ? t('Admin') : place}</small></span></button>
        <div className="header-actions">
          <LanguageSwitch className="on-dark" />
          <span className="header-who">{who}</span>
          <button className="header-link" aria-label={t('Log out')} onClick={onSignOut}><Icon name="signout" size={20} /><span>{t('Log out')}</span></button>
        </div>
      </div>
      <nav className="shortcut-bar" aria-label={t('Sections')}><div className="shortcut-inner">
        {nav.map((item) => <a key={item.id} href={`#${item.id}`} className={page === item.id || (item.id === 'patients' && (page === 'chart' || page === 'register')) ? 'active' : ''}
          onClick={(event) => { event.preventDefault(); go(item.id); }}><Icon name={item.icon} size={24} /><span>{t(String(item.label))}</span></a>)}
      </div></nav>
    </header>
    {menuOpen && <div className="menu-scrim" onClick={() => setMenuOpen(false)} />}
    <aside className={`menu-drawer${menuOpen ? ' open' : ''}`} aria-hidden={!menuOpen}>
      <div className="menu-top"><strong>{t('Menu')}</strong><button className="icon-button" onClick={() => setMenuOpen(false)} aria-label={t('Close menu')}><Icon name="close" /></button></div>
      <p className="menu-section">{isAdmin ? t('Administration') : t('Clinic')}</p>
      {nav.map((item) => <a key={item.id} href={`#${item.id}`} onClick={(event) => { event.preventDefault(); go(item.id); }}><Icon name={item.icon} />{t(String(item.label))}</a>)}
      {!isAdmin && isProvider && <a href="#register" onClick={(event) => { event.preventDefault(); go('register'); }}><Icon name="plus" />{t('Register a patient')}</a>}
      <p className="menu-section">{t('Account')}</p>
      <a href="#security" onClick={(event) => { event.preventDefault(); go('security'); }}><Icon name="shield" />{t('Sign-in security')}</a>
      <button className="menu-signout" onClick={onSignOut}><Icon name="signout" />{t('Log out')}</button>
    </aside>
    <main id="clinic-main" className="portal-main">
      {error && <div className="banner error" role="alert">{error}<button className="link-button" onClick={() => { setError(''); refresh(); }}>{t('Try again')}</button></div>}
      {page === 'security' ? <div>
        <div className="page-title"><span className="page-icon"><Icon name="shield" size={26} /></span><h1>{t('Sign-in security')}</h1></div>
        <p className="muted">{t('Signed in as')}{' '}{session.email}</p><TwoStepSettings notify={notify} /><SignedInSessions notify={notify} /></div>
        : isAdmin ? (page === 'facilities' ? <AdminFacilities notify={notify} /> : page === 'identity' ? <AdminIdentity notify={notify} />
          : page === 'organizations' ? <AdminOrganizations notify={notify} />
          : page === 'audit' ? <AdminAudit />
          : page === 'requests' ? <><PageTitle back={false} title={t('Patient requests')} icon="clipboard" /><RecordRequestsInbox admin notify={notify} /></>
          : page === 'testlab' && session.testLabEnabled ? <TestLab />
          : <Applications notify={notify} />) : !providers ? (!error && <Loading />) : <>
        {providers.length > 1 && <label className="form">{t('Clinic doctor')}<select aria-label={t('Clinic doctor')} value={me?.id ?? ''} onChange={(event) => {
            setSelectedProviderId(event.target.value); setChartId(null); setChartPatient(null); go('today');
          }}>{providers.map((p) => <option key={p.id} value={p.id}>{p.displayName}</option>)}</select>
        </label>}
        {page === 'today' && <Today key={me?.id} who={who} me={me} isProvider={isProvider} openChart={openChart} go={go} notify={notify} />}
        {page === 'inbox' && me && (isProvider
          ? <><Inbox provider={me} openChart={openChart} notify={notify} /><RecordRequestsInbox notify={notify} /></>
          : <><PageTitle title={t('In Basket')} icon="messages" /><DoctorReviewQueue key={me.id} provider={me} openChart={openChart} notify={notify} /></>)}
        {page === 'inbox' && !me && <EmptyCard icon="messages" title={t('No clinic doctor')} text={t('You are not linked to a provider yet.')} />}
        {page === 'patients' && <Patients key={me?.id} providerId={me?.id ?? null} isProvider={isProvider} openChart={openChart} go={go} />}
        {page === 'register' && <Register onDone={(id) => { refresh(); if (id) { notify(t('Patient registered.')); openChart(id); } else go('patients'); }} />}
        {page === 'chart' && chartError && <div className="banner error" role="alert">{chartError}
          <button className="link-button" onClick={refresh}>{t('Try again')}</button><button className="link-button" onClick={() => go('patients')}>{t('Back to patients')}</button></div>}
        {page === 'chart' && !chartPatient && !chartError && <Loading />}
        {page === 'chart' && chartPatient && <Chart key={chartPatient.id} patient={chartPatient} me={me} directory={directory} isProvider={isProvider}
          notify={notify} back={() => go('patients')} />}
        {page === 'schedule' && (me ? <Schedule key={me.id} provider={me} notify={notify} /> : <EmptyCard icon="visits" title={t('No schedule')} text={t('You are not linked to a provider yet.')} />)}
        {page === 'staff' && isProvider && <StaffPage notify={notify} />}
        {page === 'organization' && administers && (administersHospital
          ? <HospitalConsole memberships={memberships} notify={notify} me={session.email} />
          : <MyOrganization memberships={memberships} notify={notify} me={session.email} />)}
        {page === 'waiting' && isProvider && <WaitingRoom myId={me?.id ?? null} openChart={openChart} notify={notify} />}
        {page === 'frontdesk' && atFrontDesk && <FrontDesk memberships={memberships} notify={notify} />}
        {page === 'pharmacy' && atPharmacy && <PharmacyWorkspace notify={notify} />}
      </>}
    </main>
    <footer className="portal-footer"><span>{t('MyChart Ethiopia')}{' · '}{isAdmin ? t('Administration') : t('Clinic')}</span><span>{isAdmin ? t('Administrators cannot open patient records.') : t('Every record you open is logged and visible to the patient.')}</span></footer>
    {toast && <div className="toast" role="status"><Icon name="check" size={20} />{toast}</div>}
  </div>;
}

/* ---------------------------------- Today --------------------------------- */

function Today({ who, me, isProvider, openChart, go, notify }: {
  who: string; me: Provider | null; isProvider: boolean; openChart: (id: string) => void; go: (p: Page) => void; notify: (text: string) => void;
}) {
  const [data, setData] = useState<{ overview: DoctorDashboardData; patientCount: number } | null>(null);
  const [error, setError] = useState('');
  const [version, setVersion] = useState(0);
  useEffect(() => {
    if (!me) return;
    const controller = new AbortController();
    Promise.all([careApi.dashboard(me.id, controller.signal), careApi.searchPatients(0, '', me.id, controller.signal)])
      .then(([overview, patients]) => { if (!controller.signal.aborted) setData({ overview, patientCount: patients.totalElements }); })
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [me, version]);
  const todays = data?.overview.today ?? [];
  const upcoming = data?.overview.upcoming ?? [];
  const row = (item: DashboardAppointment) => <li key={item.appointment.id}>
    <button onClick={() => openChart(item.appointment.patientId)}>
      <DateBlock iso={item.appointment.startsAt} />
      <span className="grow"><strong>{item.patientName}</strong><SourceTag source={item.appointment.source} />
        <span className="muted">{time(item.appointment.startsAt)} · {title(item.appointment.status)}
          {item.lastChange && item.lastChangedAt && ` · ${title(item.lastChange)} ${shortDate(item.lastChangedAt)}`}</span></span>
      <Icon name="chevron" /></button>
  </li>;

  return <div>
    <section className="p-welcome"><h1>{isProvider ? `${greeting()}, ${who.split(' · ')[0]}` : greeting()}</h1><p>{longDate(new Date().toISOString())}{' · '}{t('Addis Ababa time')}</p></section>
    {!me ? <EmptyCard icon="visits" title={t('No clinic doctor')} text={t('You are not linked to a provider yet.')} /> : <>
    <div className="stat-row">
      <div className="stat-card"><span className="stat-num">{data ? todays.length : '-'}</span><span className="muted">{t('visits today')}</span></div>
      <div className="stat-card"><span className="stat-num">{data ? upcoming.length : '-'}</span><span className="muted">{t('upcoming in 30 days')}</span></div>
      <div className="stat-card"><span className="stat-num">{data?.patientCount ?? '-'}</span><span className="muted">{t('patients')}</span></div>
      {isProvider && <InboxStat provider={me} go={go} />}
      {isProvider && <button className="stat-card action" onClick={() => go('register')}><Icon name="plus" size={26} /><span>{t('Register a patient')}</span></button>}
    </div>
    {error && <div className="banner error" role="alert">{error}<button className="link-button" onClick={() => { setError(''); setVersion((v) => v + 1); }}>{t('Try again')}</button></div>}
    <section className="card list-card"><div className="card-head pad"><h2>{t('Today\'s schedule')}</h2><span className="count">{todays.length}</span></div>
      {!data ? (!error && <Loading />) : todays.length === 0 ? <p className="muted pad pad-bottom">{t('No visits booked for today.')}</p>
        : <ul className="rows clickable schedule-list">{todays.map(row)}</ul>}
    </section>
    <section className="card list-card"><div className="card-head pad"><h2>{t('Coming up')}</h2></div>
      {!data ? (!error && <Loading />) : upcoming.length === 0 ? <p className="muted pad pad-bottom">{t('Nothing booked after today.')}</p>
        : <ul className="rows clickable schedule-list">{upcoming.map(row)}</ul>}
    </section>
    {data && <section className="card list-card"><div className="card-head pad"><h2>{t('Recent cancellations and reschedules')}</h2></div>
      <p className="muted pad">{t('Latest change per appointment in the last seven days, in Addis Ababa time.')}</p>
      {data.overview.recentChanges.length === 0 ? <p className="muted pad pad-bottom">{t('No recent changes.')}</p>
        : <ul className="rows clickable schedule-list">{data.overview.recentChanges.map(row)}</ul>}
    </section>}
    <DoctorReviewQueue provider={me} openChart={openChart} notify={notify} />
    </>}
  </div>;
}

/* -------------------------------- In Basket ------------------------------- */

/** Today's count of work waiting: refills, unread messages and flagged items. */
function InboxStat({ provider, go }: { provider: Provider; go: (p: Page) => void }) {
  const [waiting, setWaiting] = useState<number | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    Promise.all([portalApi.refillInbox(controller.signal), portalApi.threads(controller.signal),
      careApi.reviewItems(provider.id, false, false, 0, controller.signal)])
      .then(([refills, threads, items]) => { if (!controller.signal.aborted) setWaiting(refills.length + threads.filter((t) => t.unread).length + items.totalElements); })
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [provider.id]);
  return <button className="stat-card action" onClick={() => go('inbox')}>
    <span className="stat-num">{waiting ?? '–'}</span><span className="muted">{t('waiting in your In Basket')}</span>
    {error && <span className="field-error" role="alert">{error}</span>}</button>;
}

function Inbox({ provider, openChart, notify }: {
  provider: Provider; openChart: (id: string) => void; notify: (t: string) => void;
}) {
  const [tab, setTab] = useState<'refills' | 'messages' | 'review'>('refills');
  const [refills, setRefills] = useState<RefillRequest[] | null>(null);
  const [threads, setThreads] = useState<ThreadSummary[] | null>(null);
  const [openId, setOpenId] = useState<string | null>(null);
  const [composing, setComposing] = useState(false);
  const [version, setVersion] = useState(0);
  const [error, setError] = useState('');
  const reload = useCallback(() => setVersion((v) => v + 1), []);
  useEffect(() => {
    const controller = new AbortController();
    Promise.all([portalApi.refillInbox(controller.signal), portalApi.threads(controller.signal)])
      .then(([r, t]) => { setRefills(r); setThreads(t); })
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [version]);
  const unread = threads?.filter((t) => t.unread).length ?? 0;

  return <div>
    <PageTitle title={t('In Basket')} icon="messages">
      {tab === 'messages' && <button className="button primary push" onClick={() => { setComposing(true); setOpenId(null); }}>
        <Icon name="plus" size={20} />{t('New message')}</button>}
    </PageTitle>
    <div className="tabs" role="tablist">
      <button role="tab" aria-selected={tab === 'refills'} className={tab === 'refills' ? 'active' : ''} onClick={() => setTab('refills')}>{t('Refill requests')}{refills && refills.length > 0 && <span className="count">{refills.length}</span>}</button>
      <button role="tab" aria-selected={tab === 'messages'} className={tab === 'messages' ? 'active' : ''} onClick={() => setTab('messages')}>{t('Patient messages')}{unread > 0 && <span className="count">{unread}</span>}</button>
      <button role="tab" aria-selected={tab === 'review'} className={tab === 'review' ? 'active' : ''} onClick={() => setTab('review')}>{t('Flagged items')}</button>
    </div>
    {error && <div className="banner error" role="alert">{error}</div>}
    {tab === 'review' ? <DoctorReviewQueue provider={provider} openChart={openChart} notify={notify} /> : !refills || !threads ? (!error && <Loading />) : tab === 'refills'
      ? (refills.length === 0 ? <EmptyCard icon="medications" title={t('No refill requests waiting')} text={t('When a patient asks for a refill, it appears here.')} />
        : <div className="stack">{refills.map((r) => <RefillCard key={r.id} refill={r} openChart={openChart}
          onDone={(text) => { notify(text); reload(); }} />)}</div>)
      : <div className="split">
        <ThreadList threads={threads} openId={openId} side="provider" onOpen={(id) => { setOpenId(id); setComposing(false); }} />
        <section className="card reader">
          {composing ? <NewPatientMessage providerId={provider.id} onSent={(id) => { setComposing(false); setOpenId(id); notify(t('Message sent.')); reload(); }}
            onCancel={() => setComposing(false)} />
            : openId ? <Conversation key={openId} threadId={openId} side="provider" onChange={reload} />
              : <div className="reader-empty"><Icon name="messages" size={36} /><p>{t('Select a conversation to read it.')}</p></div>}
        </section>
      </div>}
  </div>;
}

function RefillCard({ refill, openChart, onDone }: {
  refill: RefillRequest; openChart: (id: string) => void; onDone: (text: string) => void;
}) {
  const [denying, setDenying] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  async function decide(decision: 'APPROVED' | 'DENIED', note = '') {
    setBusy(true); setError('');
    try {
      await portalApi.decideRefill(refill.patientId, refill.id, decision, note);
      onDone(decision === 'APPROVED' ? `Refill approved for ${refill.patientName}.` : `Refill denied. ${refill.patientName} will see your note.`);
    } catch (failure) { setError(errorText(failure)); setBusy(false); }
  }
  return <section className="card med refill-card">
    <span className="med-icon"><Icon name="medications" size={26} /></span>
    <div className="med-body">
      <h2>{refill.medicationName} <span className="muted">{refill.dose}</span></h2>
      <p><button className="link-button" onClick={() => openChart(refill.patientId)}>{refill.patientName}</button></p>
      <p className="muted">{t('Requested')}{' '}{shortDate(refill.requestedAt)}{' '}{t('at')}{' '}{time(refill.requestedAt)} · {refill.refillsLeft}{' '}{t('refill')}{refill.refillsLeft === 1 ? '' : 's'}{' '}{t('left')}</p>
      {denying && <form className="form" onSubmit={(event) => { event.preventDefault(); void decide('DENIED', String(new FormData(event.currentTarget).get('note')).trim()); }}>
        <label htmlFor={`deny-${refill.id}`}>{t('Reason (the patient sees this)')}</label>
        <textarea id={`deny-${refill.id}`} name="note" rows={3} maxLength={500} required disabled={busy}
          placeholder={t('For example: please book a visit so we can check your blood pressure before renewing.')} />
        <div className="actions"><button className="button danger" disabled={busy}>{busy ? t('Sending…') : t('Deny refill')}</button>
          <button type="button" className="button" onClick={() => setDenying(false)} disabled={busy}>{t('Cancel')}</button></div>
      </form>}
      {error && <p className="field-error" role="alert">{error}</p>}
    </div>
    {!denying && <div className="refill-actions">
      <button className="button primary" disabled={busy || refill.refillsLeft <= 0} title={refill.refillsLeft <= 0 ? t('No refills left: prescribe a renewal') : undefined}
        onClick={() => void decide('APPROVED')}>{t('Approve')}</button>
      <button className="button" disabled={busy} onClick={() => setDenying(true)}>{t('Deny')}</button>
    </div>}
  </section>;
}

function NewPatientMessage({ providerId, onSent, onCancel }: {
  providerId: string; onSent: (threadId: string) => void; onCancel: () => void;
}) {
  const search = usePatientSearch(providerId);
  const [selected, setSelected] = useState<Patient | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    setBusy(true); setError('');
    try {
      const thread = await portalApi.startThread({ patientId: String(form.get('patient')), subject: String(form.get('subject')).trim(),
        body: String(form.get('body')).trim() });
      onSent(thread.id);
    } catch (failure) { setError(errorText(failure)); setBusy(false); }
  }
  return <form className="form" onSubmit={(event) => void submit(event)}>
    <h2>{t('New message')}</h2>
    <PatientSearchControls search={search} />
    <label htmlFor="msg-patient">{t('Patient')}</label>
    <select id="msg-patient" name="patient" required disabled={busy || !search.result} value={selected?.id ?? ''}
      onChange={(event) => setSelected(search.result?.content.find((p) => p.id === event.target.value) ?? null)}>
      <option value="">{t('Choose a patient')}</option>
      {selected && !search.result?.content.some((p) => p.id === selected.id) && <option value={selected.id}>{name(selected)}</option>}
      {search.result?.content.map((p) => <option key={p.id} value={p.id}>{name(p)} · {dateOnly(p.dateOfBirth)}</option>)}
    </select>
    <label htmlFor="msg-subject">{t('Subject')}</label><input id="msg-subject" name="subject" maxLength={120} required disabled={busy} />
    <label htmlFor="msg-body">{t('Message')}</label><textarea id="msg-body" name="body" rows={7} maxLength={4000} required disabled={busy} />
    <p className="hint">{t('The patient gets an email saying a message is waiting. The message itself stays in MyChart.')}</p>
    {error && <p className="field-error" role="alert">{error}</p>}
    <div className="actions"><button className="button primary" disabled={busy}>{busy ? t('Sending…') : t('Send')}</button>
      <button type="button" className="button" onClick={onCancel}>{t('Cancel')}</button></div>
  </form>;
}

/* --------------------------------- Patients ------------------------------- */

function usePatientSearch(providerId: string | null) {
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(0);
  const [result, setResult] = useState<ApiPage<Patient> | null>(null);
  const [error, setError] = useState('');
  const [version, setVersion] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    setResult(null); setError('');
    const timer = window.setTimeout(() => {
      careApi.searchPatients(page, query, providerId, controller.signal).then((value) => {
        if (!controller.signal.aborted) setResult(value);
      }).catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    }, 200);
    return () => { window.clearTimeout(timer); controller.abort(); };
  }, [page, query, providerId, version]);
  return { query, page, result, error, setPage,
    search: (value: string) => { setQuery(value); setPage(0); },
    retry: () => setVersion((v) => v + 1) };
}

function PatientSearchControls({ search }: { search: ReturnType<typeof usePatientSearch> }) {
  return <>
    <label className="search"><Icon name="search" /><span className="sr-only">{t('Search patients')}</span>
      <input type="search" value={search.query} onChange={(event) => search.search(event.target.value)} maxLength={120}
        placeholder={t('Search by name, Fayda ID or phone')} /></label>
    {search.error && <div className="banner error" role="alert">{search.error}<button type="button" className="link-button" onClick={search.retry}>{t('Try again')}</button></div>}
    <div className="actions">
      <button type="button" className="button small" disabled={!search.result || search.page === 0} onClick={() => search.setPage(search.page - 1)}>{t('Previous patients')}</button>
      <span>{search.result ? t('{0} patients · Page {1} of {2}', { 0: String(search.result.totalElements), 1: String(search.page + 1), 2: String(Math.max(1, search.result.totalPages)) }) : t('Loading patients...')}</span>
      <button type="button" className="button small" disabled={!search.result || search.page + 1 >= search.result.totalPages} onClick={() => search.setPage(search.page + 1)}>{t('Next patients')}</button>
    </div>
  </>;
}

function Patients({ providerId, isProvider, openChart, go }: {
  providerId: string | null; isProvider: boolean; openChart: (id: string) => void; go: (p: Page) => void;
}) {
  const search = usePatientSearch(providerId);
  const shown = search.result?.content ?? [];
  return <div>
    <PageTitle back={false} title={t('Patients')} icon="users">{isProvider && <button className="button primary push" onClick={() => go('register')}><Icon name="plus" size={20} />{t('Register a patient')}</button>}</PageTitle>
    <PatientSearchControls search={search} />
    {!search.result ? (!search.error && <Loading />) : shown.length === 0 ? <EmptyCard icon="users" title={search.query ? t('No matches') : t('No patients yet')}
      text={search.query ? t('Try a different name, Fayda ID or phone number.') : t('No patients assigned to this doctor are available.')} />
      : <section className="card list-card"><ul className="rows clickable">{shown.map((p) => <li key={p.id}><button onClick={() => openChart(p.id)}>
        <span className="avatar-chip small">{initials(p)}</span>
        <span className="grow"><strong>{name(p)}</strong><span className="muted">{dateOnly(p.dateOfBirth)} · {age(p.dateOfBirth)}{' '}{t('yrs')}</span></span>
        <span className="patient-meta"><span className="muted">{t('Fayda')}{' '}{masked(p.nationalId)}</span><span className="muted">{p.phoneNumber ?? t('No phone')}</span></span>
        {p.accountLinked && <span className="badge ok">{t('Portal active')}</span>}<Icon name="chevron" /></button></li>)}</ul></section>}
  </div>;
}

function Register({ onDone }: { onDone: (id?: string) => void }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [possibleDuplicate, setPossibleDuplicate] = useState(false);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    setBusy(true); setError('');
    try {
      const response = await csrfSend('/api/v1/patients', {
        givenName: String(form.get('given')).trim(), familyName: String(form.get('family')).trim(), dateOfBirth: String(form.get('dob')),
        nationalId: String(form.get('fayda')), phoneNumber: String(form.get('phone')), acknowledgePossibleDuplicate: form.get('ack') === 'on',
      });
      const body: unknown = await response.json().catch(() => ({}));
      if (!response.ok) {
        const code = typeof body === 'object' && body !== null && 'code' in body ? String(body.code) : '';
        const detail = typeof body === 'object' && body !== null && 'detail' in body ? String(body.detail) : 'Could not register the patient.';
        if (code === 'possible-duplicate') setPossibleDuplicate(true);
        throw new Error(code === 'patient-exists' ? 'This Fayda ID is already registered. Ask the patient to share their record with you instead.' : detail);
      }
      onDone((body as { id: string }).id);
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }
  return <div>
    <div className="page-title"><button className="back" onClick={() => onDone()} aria-label={t('Back to patients')}><Icon name="back" /></button>
      <span className="page-icon"><Icon name="plus" size={26} /></span><h1>{t('Register a patient')}</h1></div>
    <section className="card"><form className="form two-col" onSubmit={(event) => void submit(event)}>
      <div><label htmlFor="r-given">{t('First name')}</label><input id="r-given" name="given" maxLength={100} required disabled={busy} /></div>
      <div><label htmlFor="r-family">{t('Father\'s name')}</label><input id="r-family" name="family" maxLength={100} required disabled={busy} /></div>
      <div><label htmlFor="r-dob">{t('Date of birth')}</label><input id="r-dob" name="dob" type="date" max={todayInAddis()} required disabled={busy} /></div>
      <div><label htmlFor="r-fayda">{t('Fayda ID number')}{' '}<span className="muted inline">{t('optional')}</span></label>
        <input id="r-fayda" name="fayda" inputMode="numeric" maxLength={20} placeholder={t('12 digits')} disabled={busy} /></div>
      <div><label htmlFor="r-phone">{t('Mobile phone')}{' '}<span className="muted inline">{t('optional')}</span></label>
        <input id="r-phone" name="phone" type="tel" maxLength={24} placeholder={t('09… or +251 9…')} disabled={busy} /></div>
      {possibleDuplicate && <label className="method selected wide"><input type="checkbox" name="ack" />
        <span><strong>{t('This is a different person')}</strong><span className="muted">{t('A patient with this phone and date of birth already exists. Check with the patient before continuing.')}</span></span></label>}
      {error && <p className="field-error wide" role="alert">{error}</p>}
      <div className="actions wide"><button className="button primary" disabled={busy}>{busy ? t('Registering…') : t('Register patient')}</button>
        <button type="button" className="button" onClick={() => onDone()}>{t('Cancel')}</button></div>
    </form></section>
  </div>;
}

/* ---------------------------------- Chart --------------------------------- */

function Chart({ patient, me, directory, isProvider, notify, back }: {
  patient: ClinicPatient; me: Provider | null; directory: Provider[]; isProvider: boolean; notify: (t: string) => void; back: () => void;
}) {
  const [tab, setTab] = useState<'overview' | 'timeline' | 'record' | 'results' | 'visits' | 'book' | 'billing' | 'sharing' | 'review'>('overview');
  const [data, setData] = useState<{ appointments: Appointment[]; encounters: Encounter[]; team: Provider[]; booking: Provider[]; staff: Staff[] } | null>(null);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const owner = isProvider && me?.id === patient.ownerProviderId;
  const [inviting, setInviting] = useState(false);
  const [activation, setActivation] = useState<{ code: string; expiresAt: string } | null>(null);
  useEffect(() => {
    const controller = new AbortController(); const s = controller.signal;
    Promise.all([careApi.appointments(patient.id, s), careApi.encounters(patient.id, 0, s), careApi.patientProviders(patient.id, s),
      careApi.bookingProviders(patient.id, s), isProvider ? careApi.staff(patient.id, s) : Promise.resolve<Staff[]>([])])
      .then(([appointments, encounters, team, booking, staff]) => setData({ appointments, encounters: encounters.content, team, booking, staff }))
      .catch((failure: unknown) => { if (!s.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [patient.id, isProvider, version]);
  const run = async (work: () => Promise<unknown>, done: string) => {
    setBusy(true); setError('');
    try { await work(); notify(done); setVersion((v) => v + 1); } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  };
  const upcoming = (data?.appointments ?? []).filter((a) => a.status === 'SCHEDULED' && Date.parse(a.startsAt) > Date.now())
    .sort((a, b) => a.startsAt.localeCompare(b.startsAt));
  const providerName = (id: string) => data?.team.find((p) => p.id === id)?.displayName ?? 'Provider';

  return <div>
    <section className="chart-banner">
      <button className="back light" onClick={back} aria-label={t('Back to patients')}><Icon name="back" /></button>
      <span className="avatar-chip large">{initials(patient)}</span>
      <div className="grow"><h1>{name(patient)}</h1>
        <p>{age(patient.dateOfBirth)}{' '}{t('yrs · Born')}{' '}{dateOnly(patient.dateOfBirth)}{' · '}{t('Fayda')}{' '}{masked(patient.nationalId)} · {patient.phoneNumber ?? t('No phone')}</p></div>
      {patient.accountLinked ? <span className="badge ok">{t('Portal active')}</span> : owner && (inviting
        ? <form className="invite-inline" onSubmit={(event) => { event.preventDefault();
            const email = String(new FormData(event.currentTarget).get('email')).trim();
            void run(() => careApi.invite(email, patient.id), t('Invitation sent to {0}.', { 0: String(email) })).then(() => setInviting(false)); }}>
            <label htmlFor="invite-patient-email" className="sr-only">{t('Patient\'s email')}</label>
            <input id="invite-patient-email" name="email" type="email" maxLength={254} required disabled={busy}
              placeholder={t('{0}\'s email', { 0: String(patient.givenName) })} autoFocus />
            <button className="button on-dark" disabled={busy}>{t('Send invitation')}</button>
            <button type="button" className="button on-dark" onClick={() => setInviting(false)} disabled={busy}>{t('Cancel')}</button>
          </form>
        : <button className="button on-dark" disabled={busy} onClick={() => setInviting(true)}>{t('Invite to portal')}</button>)}
      {!patient.accountLinked && isProvider && !inviting && <button className="button on-dark" disabled={busy}
        onClick={() => void run(async () => setActivation(await portalApi.activationCode(patient.id)), t('Activation code ready.'))}>{t('Activation code')}</button>}
    </section>
    {activation && <section className="card activation-slip" data-testid="activation-slip">
      <h2>{t('MyChart Ethiopia activation code for')}{' '}{patient.givenName}</h2>
      <p className="activation-code">{activation.code}</p>
      <p>{t('Go to MyChart Ethiopia, choose')}{' '}<strong>{t('Sign up with an activation code')}</strong>{t(', and enter this code with your date of birth. It works once, until')}{' '}{dateOnly(activation.expiresAt.slice(0, 10))}.</p>
      <div className="actions no-print"><button className="button primary" onClick={() => window.print()}>{t('Print')}</button>
        <button className="button" onClick={() => setActivation(null)}>{t('Done')}</button></div>
    </section>}
    <div className="tabs" role="tablist">
      {([['overview', 'Overview'], ['timeline', 'Timeline'], ['record', 'Health record'], ['results', 'Results'], ['visits', 'Visits'], ['book', 'Book appointment'], ['billing', 'Billing'], ['sharing', 'Care team']] as const).map(([id, label]) =>
        <button key={id} role="tab" aria-selected={tab === id} onClick={() => setTab(id)}>{t(String(label))}</button>)}
      <button role="tab" aria-selected={tab === 'review'} onClick={() => setTab('review')}>{t('Flag for review')}</button>
    </div>
    {error && <div className="banner error" role="alert">{error}</div>}
    {!data ? (!error && <Loading />) : <>
      {tab === 'review' && (me && data.booking.some((p) => p.id === me.id)
        ? <ReviewFlagForm patientId={patient.id} provider={me} appointments={data.appointments}
          onSaved={() => notify(t('Item flagged for review.'))} />
        : <EmptyCard icon="clipboard" title={t('Cannot flag for this doctor')} text={t('Choose a doctor you are assigned to for this patient.')} />)}
      {tab === 'overview' && <div className="summary-grid">
        <section className="card"><h2>{t('Upcoming appointments')}</h2>
          {upcoming.length === 0 ? <p className="muted">{t('None booked.')}</p> : <ul className="rows">{upcoming.map((a) => <li key={a.id}>
            <span><strong>{longDate(a.startsAt)}</strong><SourceTag source={a.source} /><span className="muted">{time(a.startsAt)} · {a.providerName ?? providerName(a.providerId)}</span></span>
            <ConfirmButton disabled={busy} label={t('Cancel')} question={t('Cancel this appointment?')} confirmLabel={t('Cancel appointment')}
              onConfirm={() => void run(() => careApi.cancel(patient.id, a.id), t('Appointment canceled.'))} /></li>)}</ul>}
          <button className="link-button" onClick={() => setTab('book')}>{t('Book an appointment')}<Icon name="chevron" size={18} /></button></section>
        <section className="card"><h2>{t('Recent visits')}</h2>
          {data.encounters.length === 0 ? <p className="muted">{t('No visits recorded.')}</p> : <ul className="rows">{data.encounters.slice(0, 5).map((e) => <li key={e.id}>
            <span><strong>{e.visitType}</strong><SourceTag source={e.source} /><span className="muted">{shortDate(e.encounterAt)}</span></span><span className="badge ok">{title(e.status)}</span></li>)}</ul>}
          {isProvider && <button className="link-button" onClick={() => setTab('visits')}>{t('Record a visit')}<Icon name="chevron" size={18} /></button>}</section>
        <section className="card"><h2>{t('Care team')}</h2><ul className="rows">{data.team.map((p) => <li key={p.id}><span><strong>{p.displayName.split(' · ')[0]}</strong>
          <span className="muted">{p.displayName.split(' · ')[1] ?? ''}{p.id === patient.ownerProviderId ? ` · ${t('Primary')}` : ''}</span></span></li>)}</ul></section>
      </div>}

      {tab === 'timeline' && <Timeline patientId={patient.id} title={null} />}
      {tab === 'record' && <HealthRecord patientId={patient.id} canWrite={isProvider} notify={notify} />}

      {tab === 'results' && <Results patientId={patient.id} canWrite={isProvider} notify={notify} />}

      {tab === 'billing' && <Billing patientId={patient.id} notify={notify} />}

      {tab === 'visits' && <div>
        {isProvider && <section className="card"><h2>{t('Record a visit')}</h2>
          <form className="form two-col" onSubmit={(event) => { event.preventDefault(); const f = new FormData(event.currentTarget); const el = event.currentTarget;
            void run(() => careApi.createEncounter(patient.id, new Date(String(f.get('when'))).toISOString(), String(f.get('type')).trim()), t('Visit recorded.')).then(() => el.reset()); }}>
            <div><label htmlFor="v-when">{t('Date and time')}</label><input id="v-when" name="when" type="datetime-local" required disabled={busy} /></div>
            <div><label htmlFor="v-type">{t('Visit type')}</label><input id="v-type" name="type" maxLength={80} placeholder={t('e.g. Blood pressure follow-up')} required disabled={busy} /></div>
            <div className="actions wide"><button className="button primary" disabled={busy}>{t('Save visit')}</button></div>
          </form></section>}
        <section className="card list-card"><h2 className="pad">{t('Visit history')}</h2>
          {data.encounters.length === 0 ? <p className="muted pad pad-bottom">{t('No visits recorded.')}</p> : <ul className="rows">{data.encounters.map((e) => <li key={e.id}>
            <span><strong>{e.visitType}</strong><span className="muted">{longDate(e.encounterAt)} · {time(e.encounterAt)}</span></span>
            <span className="badge ok">{title(e.status)}</span></li>)}</ul>}</section>
      </div>}

      {tab === 'book' && <Booking patient={patient} providers={data.booking} busy={busy}
        book={(provider, slot) => run(() => careApi.book(patient.id, provider, slot), t('Appointment booked.')).then(() => setTab('overview'))} />}

      {tab === 'sharing' && <div className="summary-grid">
        <section className="card"><h2><Icon name="share" size={20} />{t('Doctors with access')}</h2>
          <ul className="rows">{data.team.map((p) => <li key={p.id}><span><strong>{p.displayName}</strong>
            <span className="muted">{p.id === patient.ownerProviderId ? t('Primary doctor') : t('Shared access')}</span></span>
            {owner && p.id !== patient.ownerProviderId && <button className="button small danger" disabled={busy}
              onClick={() => void run(() => careApi.share(patient.id, p.id, true), t('Access removed.'))}>{t('Remove')}</button>}</li>)}</ul>
          {owner ? <form className="form" onSubmit={(event) => { event.preventDefault(); const v = String(new FormData(event.currentTarget).get('provider'));
            if (v) void run(() => careApi.share(patient.id, v), t('Record shared.')); }}>
            <label htmlFor="share-with">{t('Share this record with')}</label>
            <select id="share-with" name="provider" disabled={busy}><option value="">{t('Choose a doctor')}</option>
              {directory.filter((d) => !data.team.some((t) => t.id === d.id)).map((d) => <option key={d.id} value={d.id}>{d.displayName}</option>)}</select>
            <div className="actions"><button className="button primary" disabled={busy}>{t('Share record')}</button></div></form>
            : <p className="muted">{t('Only the primary doctor can change who has access.')}</p>}
        </section>
        {owner && <FamilyAccess patientId={patient.id} patientName={patient.givenName} notify={notify} />}
        {isProvider && <section className="card"><h2>{t('Clinic staff on this patient')}</h2>
          {data.staff.length === 0 ? <p className="muted">{t('No staff in your clinic yet.')}</p> : <ul className="rows">{data.staff.map((s) => <li key={s.id}>
            <span><strong>{s.email}</strong><span className="muted">{s.assigned ? t('Can open this record') : t('No access')}</span></span>
            <button className={`button small${s.assigned ? ' danger' : ''}`} disabled={busy}
              onClick={() => void run(() => careApi.assign(patient.id, s.id, s.assigned), s.assigned ? t('Staff unassigned.') : t('Staff assigned.'))}>
              {s.assigned ? t('Unassign') : t('Assign')}</button></li>)}</ul>}</section>}
      </div>}
    </>}
  </div>;
}

/* --------------------------------- Results -------------------------------- */

const blankRow = (): ComponentInput & { key: number } => ({ key: Math.random(), name: '', value: '', unit: '', low: null, high: null, abnormal: false });
const nowLocal = () => {
  const d = new Date(); d.setMinutes(d.getMinutes() - d.getTimezoneOffset());
  return d.toISOString().slice(0, 16);
};

function Results({ patientId, canWrite, notify }: { patientId: string; canWrite: boolean; notify: (t: string) => void }) {
  const [results, setResults] = useState<LabResult[] | null>(null);
  const [version, setVersion] = useState(0);
  const [entering, setEntering] = useState(false);
  const [openId, setOpenId] = useState<string | null>(null);
  const [error, setError] = useState('');
  const reload = () => setVersion((v) => v + 1);
  useEffect(() => {
    const controller = new AbortController();
    portalApi.results(patientId, controller.signal).then(setResults)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [patientId, version]);
  const waiting = results?.filter((r) => !r.released).length ?? 0;

  return <div>
    {error && <div className="banner error" role="alert">{error}</div>}
    {canWrite && (entering
      ? <ResultForm patientId={patientId} onCancel={() => setEntering(false)}
        onSaved={(released) => { setEntering(false); notify(released ? t('Result saved and released to the patient.') : t('Result saved. Release it when you are ready.')); reload(); }} />
      : <div className="actions"><button className="button primary" onClick={() => setEntering(true)}><Icon name="plus" size={20} />{t('Enter a result')}</button></div>)}
    {waiting > 0 && <p className="banner warn-banner">{waiting}{' '}{t('result')}{waiting === 1 ? t(' is') : t('s are')}{' '}{t('not visible to the patient yet.')}</p>}
    {!results ? (!error && <Loading />) : results.length === 0 ? <EmptyCard icon="results" title={t('No results')} text={t('Results entered for this patient appear here.')} />
      : <div className="stack">{results.map((r) => <ResultCard key={r.id} patientId={patientId} result={r} canWrite={canWrite}
        open={openId === r.id} toggle={() => setOpenId(openId === r.id ? null : r.id)} onChange={(text) => { notify(text); reload(); }} />)}</div>}
  </div>;
}

function ResultCard({ patientId, result, canWrite, open, toggle, onChange }: {
  patientId: string; result: LabResult; canWrite: boolean; open: boolean; toggle: () => void; onChange: (text: string) => void;
}) {
  const [releasing, setReleasing] = useState(false);
  const [confirmError, setConfirmError] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const flagged = result.components.filter((c) => c.flag);
  const act = async (work: () => Promise<unknown>, text: string) => {
    setBusy(true); setError('');
    try { await work(); onChange(text); } catch (failure) { setError(errorText(failure)); setBusy(false); }
  };
  return <section className="card result-card">
    <button className="result-head" onClick={toggle} aria-expanded={open}>
      <span className="grow"><strong>{result.name}</strong>
        <span className="muted">{t('Collected')}{' '}{shortDate(result.collectedAt)}{' '}{t('at')}{' '}{time(result.collectedAt)} · {result.orderedBy}</span><SourceTag source={result.source} /></span>
      <span className="row-end">
        {flagged.length > 0 && <span className="badge warn">{flagged.length}{' '}{t('flagged')}</span>}
        {result.status === 'PRELIMINARY' && <span className="badge">{t('Preliminary')}</span>}
        <span className={`badge ${result.released ? 'ok' : ''}`}>{result.released ? (result.isNew ? t('Released · not yet seen') : t('Seen by patient')) : t('Not released')}</span>
        <Icon name="chevron" /></span>
    </button>
    {open && <div className="result-body">
      <table className="result-table"><thead><tr><th>{t('Component')}</th><th>{t('Value')}</th><th>{t('Range')}</th></tr></thead>
        <tbody>{result.components.map((c) => <tr key={c.name} className={c.flag ? 'flagged' : ''}>
          <td>{c.name}</td><td><strong>{c.value} {c.unit}</strong>{c.flag && <span className="flag">{flagLabel(c.flag)}</span>}</td>
          <td className="muted">{c.range ? `${c.range} ${c.unit}` : '—'}</td></tr>)}</tbody></table>
      {result.note && <div className="note"><strong>{t('Note to the patient')}</strong><p>{result.note}</p></div>}
      {error && <p className="field-error" role="alert">{error}</p>}
      {canWrite && releasing && <form className="form" onSubmit={(event) => { event.preventDefault();
        void act(() => portalApi.releaseResult(patientId, result.id, String(new FormData(event.currentTarget).get('note')).trim()), 'Result released to the patient.'); }}>
        <label htmlFor={`rn-${result.id}`}>{t('Note to the patient (optional)')}</label>
        <textarea id={`rn-${result.id}`} name="note" rows={3} maxLength={1000} defaultValue={result.note ?? ''} disabled={busy}
          placeholder={t('Explain what the result means and what happens next.')} />
        <div className="actions"><button className="button primary" disabled={busy}>{busy ? t('Releasing…') : t('Release to patient')}</button>
          <button type="button" className="button" onClick={() => setReleasing(false)} disabled={busy}>{t('Cancel')}</button></div>
      </form>}
      {canWrite && confirmError && <div className="danger-confirm" role="alertdialog" aria-label={t('Confirm entered in error')}>
        <p>{t('Mark this result as entered in error? It disappears from the record for everyone, including the patient. It stays in the database and the access log.')}</p>
        <div className="actions"><button className="button danger" disabled={busy}
          onClick={() => void act(() => portalApi.setResultStatus(patientId, result.id, 'ENTERED_IN_ERROR'), 'Result marked as entered in error.')}>{t('Mark entered in error')}</button>
          <button className="button" onClick={() => setConfirmError(false)} disabled={busy}>{t('Keep it')}</button></div>
      </div>}
      {canWrite && !releasing && !confirmError && <div className="actions">
        {!result.released && <button className="button primary" disabled={busy} onClick={() => setReleasing(true)}>{t('Release to patient…')}</button>}
        {result.status === 'PRELIMINARY' && <button className="button" disabled={busy}
          onClick={() => void act(() => portalApi.setResultStatus(patientId, result.id, 'FINAL'), 'Result marked final.')}>{t('Mark final')}</button>}
        <button className="button danger" disabled={busy} onClick={() => setConfirmError(true)}>{t('Entered in error…')}</button>
      </div>}
    </div>}
  </section>;
}

function ResultForm({ patientId, onSaved, onCancel }: { patientId: string; onSaved: (released: boolean) => void; onCancel: () => void }) {
  const [rows, setRows] = useState(() => [blankRow(), blankRow(), blankRow()]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const update = (key: number, change: Partial<ComponentInput>) => setRows((current) => current.map((r) => r.key === key ? { ...r, ...change } : r));
  const number = (value: string) => value.trim() === '' ? null : Number(value.replace(',', '.'));

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    // Which save button was pressed.
    const release = ((event.nativeEvent as SubmitEvent).submitter as HTMLButtonElement | null)?.value === 'release';
    const form = new FormData(event.currentTarget);
    const components = rows.filter((r) => r.name.trim() || r.value.trim()).map(({ key: _key, ...r }) => ({ ...r, name: r.name.trim(), value: r.value.trim(), unit: r.unit.trim() }));
    if (components.length === 0) { setError(t('Add at least one value.')); return; }
    if (components.some((c) => !c.name || !c.value)) { setError(t('Each row needs a name and a value.')); return; }
    if (components.some((c) => (c.low !== null && Number.isNaN(c.low)) || (c.high !== null && Number.isNaN(c.high)))) { setError(t('Ranges must be numbers.')); return; }
    setBusy(true); setError('');
    try {
      await portalApi.recordResult(patientId, { name: String(form.get('name')).trim(), collectedAt: new Date(String(form.get('collected'))).toISOString(),
        status: form.get('final') ? 'FINAL' : 'PRELIMINARY', components, note: String(form.get('note')).trim(), release });
      onSaved(release);
    } catch (failure) { setError(errorText(failure)); setBusy(false); }
  }
  return <section className="card"><h2>{t('Enter a result')}</h2>
    <form className="form" onSubmit={(event) => void submit(event)}>
      <div className="two-col">
        <div><label htmlFor="res-name">{t('Test')}</label><input id="res-name" name="name" maxLength={120} required disabled={busy} placeholder={t('e.g. Complete blood count')} /></div>
        <div><label htmlFor="res-collected">{t('Collected')}</label><input id="res-collected" name="collected" type="datetime-local" max={nowLocal()} defaultValue={nowLocal()} required disabled={busy} /></div>
      </div>
      <table className="entry-table"><thead><tr><th>{t('Component')}</th><th>{t('Value')}</th><th>{t('Unit')}</th><th>{t('Low')}</th><th>{t('High')}</th><th>{t('Abnormal')}</th><th /></tr></thead>
        <tbody>{rows.map((r, index) => <tr key={r.key}>
          <td><input aria-label={t('Component {0} name', { 0: String(index + 1) })} value={r.name} maxLength={80} disabled={busy} onChange={(e) => update(r.key, { name: e.target.value })} /></td>
          <td><input aria-label={t('Component {0} value', { 0: String(index + 1) })} value={r.value} maxLength={40} disabled={busy} onChange={(e) => update(r.key, { value: e.target.value })} /></td>
          <td><input aria-label={t('Component {0} unit', { 0: String(index + 1) })} value={r.unit} maxLength={20} disabled={busy} onChange={(e) => update(r.key, { unit: e.target.value })} /></td>
          <td><input aria-label={t('Component {0} low', { 0: String(index + 1) })} inputMode="decimal" disabled={busy} onChange={(e) => update(r.key, { low: number(e.target.value) })} /></td>
          <td><input aria-label={t('Component {0} high', { 0: String(index + 1) })} inputMode="decimal" disabled={busy} onChange={(e) => update(r.key, { high: number(e.target.value) })} /></td>
          <td className="center"><input type="checkbox" aria-label={t('Component {0} abnormal', { 0: String(index + 1) })} checked={r.abnormal} disabled={busy}
            title={t('For values that are not numbers, such as Positive')} onChange={(e) => update(r.key, { abnormal: e.target.checked })} /></td>
          <td><button type="button" className="icon-button" aria-label={t('Remove row {0}', { 0: String(index + 1) })} disabled={busy || rows.length === 1}
            onClick={() => setRows((current) => current.filter((x) => x.key !== r.key))}><Icon name="close" size={18} /></button></td>
        </tr>)}</tbody></table>
      <button type="button" className="link-button" disabled={busy || rows.length >= 50} onClick={() => setRows((current) => [...current, blankRow()])}>
        <Icon name="plus" size={18} />{t('Add a row')}</button>
      <p className="hint">{t('High and low flags are worked out from the range. Tick Abnormal for values that are not numbers, such as Positive.')}</p>
      <label className="check"><input type="checkbox" name="final" disabled={busy} />{' '}{t('This is the final result')}</label>
      <label htmlFor="res-note">{t('Note to the patient (optional)')}</label>
      <textarea id="res-note" name="note" rows={3} maxLength={1000} disabled={busy} placeholder={t('Explain what the result means and what happens next.')} />
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions">
        <button className="button primary" name="action" value="release" disabled={busy}>{t('Save and release to patient')}</button>
        <button className="button" name="action" value="save" disabled={busy}>{t('Save without releasing')}</button>
        <button type="button" className="button" onClick={onCancel} disabled={busy}>{t('Cancel')}</button>
      </div>
    </form>
  </section>;
}

/* --------------------------------- Billing -------------------------------- */

function Billing({ patientId, notify }: { patientId: string; notify: (t: string) => void }) {
  const [bills, setBills] = useState<Bill[] | null>(null);
  const [payments, setPayments] = useState<PaymentRecord[]>([]);
  const [billingFacilities, setBillingFacilities] = useState<{ id: string; name: string }[]>([]);
  const [version, setVersion] = useState(0);
  const [voiding, setVoiding] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    portalApi.bills(patientId, controller.signal).then(setBills)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    portalApi.payments(patientId, controller.signal).then(setPayments)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    portalApi.billingFacilities(patientId, controller.signal).then(setBillingFacilities)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [patientId, version]);
  const review = payments.filter((p) => p.needsReview);
  const today = todayInAddis();
  const inDays = (days: number) => { const d = new Date(`${today}T12:00:00Z`); d.setUTCDate(d.getUTCDate() + days); return d.toISOString().slice(0, 10); };
  const act = async (work: () => Promise<unknown>, text: string, after?: () => void) => {
    setBusy(true); setError('');
    try { await work(); notify(text); after?.(); setVersion((v) => v + 1); } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  };
  const due = (bills ?? []).filter((b) => b.status === 'DUE').reduce((sum, b) => sum + b.amountEtb, 0);

  return <div className="summary-grid">
    {review.length > 0 && <section className="card wide-card warn-card" data-testid="payments-review"><h2>{t('Payments to check')}</h2>
      <p className="muted">{t('The payment provider confirmed these, but they should not have been taken. Refund each one in the payment provider\'s dashboard, then record the refund reference here.')}</p>
      <ul className="rows">{review.map((p) => <li key={p.txRef} className="bill-row">
        <span><strong>{birr.format(p.amountEtb)} · {p.billDescription}</strong>
          <span className="muted">{p.reviewReason}</span>
          <span className="muted">{t('Reference')}{' '}{p.txRef}{' · '}{t('started')}{' '}{shortDate(p.createdAt)}</span></span>
        <form className="form inline-form" onSubmit={(event) => { event.preventDefault(); const f = new FormData(event.currentTarget);
          void act(() => portalApi.recordRefund(patientId, p.txRef, String(f.get('reference')).trim(), String(f.get('note') ?? '').trim()), 'Refund recorded.'); }}>
          <div className="two-col"><div><label htmlFor={`rf-${p.txRef}`}>{t('Refund reference')}</label>
            <input id={`rf-${p.txRef}`} name="reference" required maxLength={100} disabled={busy} /></div>
            <div><label htmlFor={`rfn-${p.txRef}`}>{t('Note')}{' '}<span className="muted inline">{t('optional')}</span></label>
            <input id={`rfn-${p.txRef}`} name="note" maxLength={200} disabled={busy} /></div></div>
          <div className="actions"><button className="button primary" disabled={busy}>{t('Record refund')}</button></div>
        </form></li>)}</ul>
    </section>}
    <section className="card"><h2>{t('New bill')}</h2>
      <form className="form" onSubmit={(event) => { event.preventDefault(); const form = event.currentTarget; const f = new FormData(form);
        void act(() => portalApi.createBill(patientId, { description: String(f.get('description')).trim(), serviceDate: String(f.get('service')),
          dueDate: String(f.get('due')), amountEtb: String(f.get('amount')).trim(), facilityId: String(f.get('facility') ?? '') || null }), 'Bill created. The patient was notified.', () => form.reset()); }}>
        <label htmlFor="bill-facility">{t('Billing institution')}</label>
        <select id="bill-facility" name="facility" disabled={busy}>
          <option value="">{t('Independent bill — you are the issuer')}</option>
          {billingFacilities.map((f) => <option key={f.id} value={f.id}>{f.name}</option>)}
        </select>
        <label htmlFor="bill-desc">{t('Description')}</label>
        <input id="bill-desc" name="description" maxLength={200} required disabled={busy} placeholder={t('e.g. Office visit and lipid panel')} />
        <div className="two-col">
          <div><label htmlFor="bill-amount">{t('Amount (ETB)')}</label>
            <input id="bill-amount" name="amount" inputMode="decimal" pattern="\d{1,7}(\.\d{1,2})?" required disabled={busy} placeholder="600.00" /></div>
          <div><label htmlFor="bill-service">{t('Service date')}</label>
            <input id="bill-service" name="service" type="date" max={today} defaultValue={today} required disabled={busy} /></div>
          <div><label htmlFor="bill-due">{t('Due date')}</label>
            <input id="bill-due" name="due" type="date" min={today} defaultValue={inDays(30)} required disabled={busy} /></div>
        </div>
        {error && <p className="field-error" role="alert">{error}</p>}
        <div className="actions"><button className="button primary" disabled={busy}>{t('Create bill')}</button></div>
      </form>
    </section>
    <section className="card list-card"><div className="card-head pad"><h2>{t('Statements')}</h2><span className="muted">{t('Due')}{' '}{birr.format(due)}</span></div>
      {!bills ? <Loading /> : bills.length === 0 ? <p className="muted pad pad-bottom">{t('No bills yet.')}</p> : <ul className="rows">{bills.map((b) => <li key={b.id} className="bill-row">
        <span><strong>{b.description}</strong><span className="muted">{t('Service')}{' '}{dateOnly(b.serviceDate)} · {b.status === 'PAID' && b.paidAt ? t('Paid {0} · {1}', { 0: String(shortDate(b.paidAt)), 1: String(b.receipt) })
          : b.status === 'VOID' ? t('Voided: {0}', { 0: String(b.voidReason) }) : t('Due {0}', { 0: String(dateOnly(b.dueDate)) })}</span></span>
        <span className="row-end"><strong className={b.status === 'VOID' ? 'struck' : ''}>{birr.format(b.amountEtb)}</strong>
          <span className={`badge ${b.status === 'PAID' ? 'ok' : b.status === 'DUE' ? 'warn' : ''}`}>{b.status === 'DUE' ? (b.pendingTxRef ? t('Paying') : t('Due')) : title(b.status)}</span>
          {b.canManage && b.status === 'DUE' && !b.pendingTxRef && voiding !== b.id && <button className="button small danger" disabled={busy} onClick={() => setVoiding(b.id)}>{t('Void…')}</button>}</span>
        {voiding === b.id && <form className="form inline-form" onSubmit={(event) => { event.preventDefault();
          void act(() => portalApi.voidBill(patientId, b.id, String(new FormData(event.currentTarget).get('reason')).trim()), 'Bill voided.', () => setVoiding(null)); }}>
          <label htmlFor={`void-${b.id}`}>{t('Reason (the patient sees this)')}</label>
          <input id={`void-${b.id}`} name="reason" maxLength={200} required disabled={busy} placeholder={t('e.g. Entered twice')} />
          <div className="actions"><button className="button danger" disabled={busy}>{t('Void bill')}</button>
            <button type="button" className="button" onClick={() => setVoiding(null)} disabled={busy}>{t('Cancel')}</button></div>
        </form>}
      </li>)}</ul>}
    </section>
  </div>;
}

/** The primary doctor can give a parent or guardian access, for example for a young child. */
function FamilyAccess({ patientId, patientName, notify }: { patientId: string; patientName: string; notify: (t: string) => void }) {
  const [proxies, setProxies] = useState<Proxy[] | null>(null);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    portalApi.proxies(patientId, controller.signal).then(setProxies)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [patientId, version]);
  const act = async (work: () => Promise<unknown>, text: string, after?: () => void) => {
    setBusy(true); setError('');
    try { await work(); notify(text); after?.(); setVersion((v) => v + 1); } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  };
  const current = (proxies ?? []).filter((p) => p.state === 'ACTIVE' || p.state === 'PENDING');
  return <section className="card"><h2>{t('Family access')}</h2>
    <p className="muted">{t('People who can use MyChart for')}{' '}{patientName}{t(', such as a parent of a child.')}</p>
    {current.length === 0 ? <p className="muted">{t('No one has family access.')}</p> : <ul className="rows">{current.map((p) => <li key={p.id}>
      <span><strong>{p.email}</strong><span className="muted">{title(p.relationship)} · {p.state === 'ACTIVE' ? t('Active') : t('Invited')}</span></span>
      <button className="button small danger" disabled={busy}
        onClick={() => void act(() => portalApi.revokeProxy(patientId, p.id), 'Family access ended.')}>{p.state === 'ACTIVE' ? t('End') : t('Cancel')}</button></li>)}</ul>}
    <form className="form" onSubmit={(event) => { event.preventDefault(); const form = event.currentTarget; const f = new FormData(form);
      void act(() => portalApi.inviteProxy(patientId, String(f.get('email')).trim(), String(f.get('relationship')) as ProxyRelationship),
        'Invitation sent.', () => form.reset()); }}>
      <div className="two-col">
        <div><label htmlFor="fa-email">{t('Email')}</label><input id="fa-email" name="email" type="email" maxLength={254} required disabled={busy} /></div>
        <div><label htmlFor="fa-rel">{t('Relationship')}</label><select id="fa-rel" name="relationship" disabled={busy}>
          <option value="PARENT">{t('Parent')}</option><option value="GUARDIAN">{t('Legal guardian')}</option><option value="CAREGIVER">{t('Caregiver')}</option>
          <option value="SPOUSE">{t('Spouse')}</option><option value="CHILD">{t('Adult child')}</option><option value="OTHER">{t('Other')}</option></select></div>
      </div>
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions"><button className="button" disabled={busy}>{t('Send invitation')}</button></div>
    </form>
  </section>;
}

function Booking({ patient, providers, busy, book }: {
  patient: ClinicPatient; providers: Provider[]; busy: boolean; book: (provider: string, slot: string) => Promise<unknown>;
}) {
  const [provider, setProvider] = useState(providers[0]?.id ?? '');
  const [date, setDate] = useState(todayInAddis());
  const [slots, setSlots] = useState<Slot[] | null>(null);
  const [slot, setSlot] = useState('');
  useEffect(() => {
    if (!provider) return;
    const controller = new AbortController(); setSlots(null); setSlot('');
    careApi.slots(provider, date, controller.signal).then(setSlots).catch(() => { if (!controller.signal.aborted) setSlots([]); });
    return () => controller.abort();
  }, [provider, date]);
  if (providers.length === 0) return <EmptyCard icon="visits" title={t('No bookable doctors')} text={t('No doctor on {0}\'s care team has open hours.', { 0: String(patient.givenName) })} />;
  return <section className="card form">
    <div className="two-col">
      <div><label htmlFor="b-doc">{t('Doctor')}</label><select id="b-doc" value={provider} onChange={(event) => setProvider(event.target.value)}>
        {providers.map((p) => <option key={p.id} value={p.id}>{p.displayName}</option>)}</select></div>
      <div><label htmlFor="b-date">{t('Date')}</label><input id="b-date" type="date" min={todayInAddis()} value={date} onChange={(event) => setDate(event.target.value)} /></div>
    </div>
    {slots === null ? <p className="muted">{t('Finding open times…')}</p> : slots.length === 0 ? <p className="muted">{t('No open times on this day.')}</p>
      : <div className="slots">{slots.map((s) => <button key={s.startsAt} type="button" className={slot === s.startsAt ? 'slot selected' : 'slot'}
        aria-pressed={slot === s.startsAt} onClick={() => setSlot(s.startsAt)}>{time(s.startsAt)}</button>)}</div>}
    <div className="actions"><button className="button primary" disabled={!slot || busy} onClick={() => void book(provider, slot)}>
      {slot ? t('Book {0} at {1}', { 0: String(fmt(slot, { weekday: 'short', month: 'short', day: 'numeric' })), 1: String(time(slot)) }) : t('Choose a time')}</button></div>
  </section>;
}

/* -------------------------------- Schedule -------------------------------- */

function Schedule({ provider, notify }: { provider: Provider; notify: (t: string) => void }) {
  const [windows, setWindows] = useState<AvailabilityWindow[] | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const load = useCallback((signal?: AbortSignal) => careApi.availability(provider.id, signal ?? new AbortController().signal)
    .then(setWindows).catch((failure: unknown) => setError(errorText(failure))), [provider.id]);
  useEffect(() => { const c = new AbortController(); void load(c.signal); return () => c.abort(); }, [load]);
  const save = async (next: AvailabilityWindow[], done: string) => {
    setBusy(true); setError('');
    try { await careApi.replaceAvailability(provider.id, next); notify(done); await load(); } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  };
  const hhmm = (t: string) => t.slice(0, 5);
  return <div>
    <PageTitle back={false} title={t('Schedule')} icon="visits" />
    <p className="lead">{t('Weekly hours for')}{' '}{provider.displayName}{t('. Patients can book 30-minute visits inside these hours, in Addis Ababa time.')}</p>
    {error && <div className="banner error" role="alert">{error}</div>}
    <div className="summary-grid">
      <section className="card"><h2>{t('Weekly hours')}</h2>
        {windows === null ? <Loading /> : <ul className="rows week">{DAYS.map((d) => {
          const list = windows.filter((w) => w.dayOfWeek === d);
          return <li key={d}><strong>{title(d)}</strong><span className="row-end">{list.length === 0 ? <span className="muted">{t('Closed')}</span>
            : list.map((w) => <span key={w.startTime} className="hours-chip">{hhmm(w.startTime)}–{hhmm(w.endTime)}
              <button aria-label={t('Remove {0} {1}', { 0: String(title(d)), 1: String(hhmm(w.startTime)) })} disabled={busy}
                onClick={() => void save(windows.filter((x) => x !== w), 'Hours removed.')}><Icon name="close" size={14} /></button></span>)}</span></li>;
        })}</ul>}</section>
      <div>
        <section className="card"><h2>{t('Add hours')}</h2>
          <form className="form" onSubmit={(event) => { event.preventDefault(); const f = new FormData(event.currentTarget);
            if (windows) void save([...windows, { dayOfWeek: String(f.get('day')), startTime: `${String(f.get('start'))}:00`, endTime: `${String(f.get('end'))}:00` }], 'Hours added.'); }}>
            <label htmlFor="h-day">{t('Day')}</label><select id="h-day" name="day">{DAYS.map((d) => <option key={d} value={d}>{title(d)}</option>)}</select>
            <div className="two-col"><div><label htmlFor="h-start">{t('From')}</label><input id="h-start" name="start" type="time" required defaultValue="08:30" /></div>
              <div><label htmlFor="h-end">{t('To')}</label><input id="h-end" name="end" type="time" required defaultValue="12:30" /></div></div>
            <div className="actions"><button className="button primary" disabled={busy}>{t('Add hours')}</button></div></form></section>
        <section className="card"><h2>{t('Time off')}</h2>
          <form className="form" onSubmit={(event) => { event.preventDefault(); const f = new FormData(event.currentTarget); const el = event.currentTarget;
            setBusy(true); careApi.timeOff(provider.id, new Date(String(f.get('from'))).toISOString(), new Date(String(f.get('to'))).toISOString())
              .then(() => { notify(t('Time off added. Those hours are no longer bookable.')); el.reset(); })
              .catch((failure: unknown) => setError(errorText(failure))).finally(() => setBusy(false)); }}>
            <div className="two-col"><div><label htmlFor="t-from">{t('From')}</label><input id="t-from" name="from" type="datetime-local" required /></div>
              <div><label htmlFor="t-to">{t('To')}</label><input id="t-to" name="to" type="datetime-local" required /></div></div>
            <div className="actions"><button className="button" disabled={busy}>{t('Block this time')}</button></div></form></section>
      </div>
    </div>
  </div>;
}

/* ---------------------------------- Staff --------------------------------- */

function StaffPage({ notify }: { notify: (t: string) => void }) {
  const [staff, setStaff] = useState<Staff[] | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const load = useCallback(() => careApi.staff(null, new AbortController().signal).then(setStaff).catch((f: unknown) => setError(errorText(f))), []);
  useEffect(() => { void load(); }, [load]);
  return <div>
    <PageTitle back={false} title={t('Staff')} icon="profile" />
    <p className="lead">{t('Nurses and front-desk staff can manage your schedule. They open a patient\'s record only after you assign them to that patient.')}</p>
    {error && <div className="banner error" role="alert">{error}</div>}
    <div className="summary-grid">
      <section className="card list-card"><h2 className="pad">{t('Your staff')}</h2>
        {staff === null ? <Loading /> : staff.length === 0 ? <p className="muted pad pad-bottom">{t('No staff yet.')}</p> : <ul className="rows">{staff.map((s) => <li key={s.id}>
          <span className="grow"><strong>{s.email}</strong></span>
          <ConfirmButton disabled={busy} label={t('Remove')} question={t('Remove {0} from your clinic?', { 0: String(s.email) })} confirmLabel={t('Remove')}
            onConfirm={() => { setBusy(true); careApi.revokeStaff(s.id).then(() => { notify(t('Staff removed.')); return load(); })
              .catch((f: unknown) => setError(errorText(f))).finally(() => setBusy(false)); }} /></li>)}</ul>}
      </section>
      <section className="card"><h2>{t('Invite staff')}</h2>
        <form className="form" onSubmit={(event) => { event.preventDefault(); const el = event.currentTarget; const email = String(new FormData(el).get('email')).trim();
          setBusy(true); careApi.invite(email).then(() => { notify(t('Invitation sent to {0}.', { 0: String(email) })); el.reset(); })
            .catch((f: unknown) => setError(errorText(f))).finally(() => setBusy(false)); }}>
          <label htmlFor="s-email">{t('Work email')}</label><input id="s-email" name="email" type="email" required maxLength={254} disabled={busy} />
          <p className="hint">{t('They receive a link that expires in 48 hours.')}</p>
          <div className="actions"><button className="button primary" disabled={busy}>{t('Send invitation')}</button></div></form></section>
    </div>
  </div>;
}

/* ------------------------------- Applications ----------------------------- */

function Applications({ notify }: { notify: (t: string) => void }) {
  const [status, setStatus] = useState<ApplicationStatus>('PENDING');
  const [items, setItems] = useState<ProviderApplication[] | null>(null);
  const [reasons, setReasons] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [version, setVersion] = useState(0);
  useEffect(() => {
    const controller = new AbortController(); setItems(null);
    onboardingApi.applications(status, 0, controller.signal).then((page) => setItems(page.content))
      .catch((f: unknown) => { if (!controller.signal.aborted) setError(errorText(f)); });
    return () => controller.abort();
  }, [status, version]);
  async function decide(app: ProviderApplication, approve: boolean) {
    setBusy(true); setError('');
    try {
      if (approve) await onboardingApi.approve(app.id); else await onboardingApi.deny(app.id, reasons[app.id]?.trim() ?? '');
      notify(approve ? t('{0} approved. They can now log in.', { 0: String(app.displayName) }) : t('Application denied.')); setVersion((v) => v + 1);
    } catch (failure) { setError(failure instanceof ApiError && failure.status === 409 ? t('Someone else already reviewed this application.') : errorText(failure)); }
    finally { setBusy(false); }
  }
  return <div>
    <PageTitle back={false} title={t('Doctor and clinic applications')} icon="clipboard" />
    <div className="tabs" role="tablist">{(['PENDING', 'APPROVED', 'DENIED'] as const).map((s) =>
      <button key={s} role="tab" aria-selected={status === s} onClick={() => setStatus(s)}>{title(s)}</button>)}</div>
    {error && <div className="banner error" role="alert">{error}</div>}
    {items === null ? (!error && <Loading />) : items.length === 0 ? <EmptyCard icon="clipboard" title={t('No {0} applications', { 0: String(status.toLowerCase()) })} text={t('New applications appear here for review.')} />
      : <div className="stack">{items.map((a) => <section key={a.id} className="card application">
        <div className="grow"><h2>{a.displayName}</h2><p className="muted">{a.email}{' · '}{t('Applied')}{' '}{shortDate(a.submittedAt)}</p>
          {a.reviewedBy && <p className="muted">{t('Reviewed by')}{' '}{a.reviewedBy}{a.reviewedAt ? t(' on {0}', { 0: String(shortDate(a.reviewedAt)) }) : ''}{a.denialReason ? ` · ${t('Reason: {0}', { 0: String(a.denialReason) })}` : ''}</p>}</div>
        {a.status === 'PENDING' && <div className="form review">
          <label htmlFor={`reason-${a.id}`}>{t('Reason if denying')}</label>
          <input id={`reason-${a.id}`} value={reasons[a.id] ?? ''} maxLength={500} disabled={busy}
            onChange={(event) => setReasons((r) => ({ ...r, [a.id]: event.target.value }))} />
          <div className="actions"><button className="button primary" disabled={busy} onClick={() => void decide(a, true)}>{t('Approve')}</button>
            <button className="button danger" disabled={busy || !(reasons[a.id]?.trim())} onClick={() => void decide(a, false)}>{t('Deny')}</button></div>
        </div>}
        {a.status !== 'PENDING' && <span className={`badge ${a.status === 'APPROVED' ? 'ok' : 'danger'}`}>{title(a.status)}</span>}
      </section>)}</div>}
  </div>;
}

/* ------------------------------ Health record ----------------------------- */

const SEVERITIES: Severity[] = ['MILD', 'MODERATE', 'SEVERE'];

function HealthRecord({ patientId, canWrite, notify }: { patientId: string; canWrite: boolean; notify: (t: string) => void }) {
  const [data, setData] = useState<{ allergies: Allergy[]; conditions: Condition[]; medications: Medication[]; refills: RefillRequest[] } | null>(null);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController(); const s = controller.signal;
    Promise.all([portalApi.allergies(patientId, s), portalApi.conditions(patientId, s), portalApi.medications(patientId, s),
      portalApi.refillRequests(patientId, s)])
      .then(([allergies, conditions, medications, refills]) => setData({ allergies, conditions, medications, refills }))
      .catch((failure: unknown) => { if (!s.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [patientId, version]);
  const run = async (work: () => Promise<unknown>, done: string, form?: HTMLFormElement) => {
    setBusy(true); setError('');
    try { await work(); notify(done); form?.reset(); setVersion((v) => v + 1); }
    catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  };
  const mark = (kind: 'allergies' | 'conditions' | 'medications', id: string, status: string, done: string) => {
    void run(() => portalApi.setStatus(patientId, kind, id, status), done);
  };
  const pending = (data?.refills ?? []).filter((r) => r.status === 'PENDING');
  if (!data) return error ? <div className="banner error" role="alert">{error}</div> : <Loading />;

  return <div>
    {error && <div className="banner error" role="alert">{error}</div>}
    {pending.length > 0 && <div className="banner warn" role="note"><Icon name="medications" size={20} />{t('Refill requested:')}{' '}{pending.map((r) => `${r.medicationName} (${shortDate(r.requestedAt)})`).join(', ')}</div>}
    <div className="summary-grid">
      <section className="card"><h2>{t('Allergies')}</h2>
        {data.allergies.length === 0 ? <p className="muted">{t('No known allergies.')}</p> : <ul className="rows">{data.allergies.map((a) => <li key={a.id}>
          <span><strong>{a.substance}</strong><SourceTag source={a.source} /><span className="muted">{a.reaction ?? t('Reaction not recorded')}</span></span>
          <span className="row-end"><span className={`badge ${a.severity === 'SEVERE' ? 'danger' : 'warn'}`}>{title(a.severity)}</span>
            {canWrite && !a.source && <ConfirmButton className="button small" disabled={busy} label={t('Remove')} question={t('Entered in error? It leaves the record but stays in its history.')}
              confirmLabel={t('Remove')} onConfirm={() => mark('allergies', a.id, 'ENTERED_IN_ERROR', 'Allergy removed.')} />}</span></li>)}</ul>}
        {canWrite && <form className="form" onSubmit={(event) => { event.preventDefault(); const el = event.currentTarget; const f = new FormData(el);
          void run(() => portalApi.recordAllergy(patientId, { substance: String(f.get('substance')).trim(), reaction: String(f.get('reaction')).trim(),
            severity: String(f.get('severity')) as Severity }), t('Allergy added.'), el); }}>
          <div className="two-col"><div><label htmlFor="al-sub">{t('Allergic to')}</label><input id="al-sub" name="substance" maxLength={120} required disabled={busy} /></div>
            <div><label htmlFor="al-sev">{t('Severity')}</label><select id="al-sev" name="severity" disabled={busy}>{SEVERITIES.map((v) => <option key={v} value={v}>{title(v)}</option>)}</select></div></div>
          <label htmlFor="al-react">{t('Reaction')}</label><input id="al-react" name="reaction" maxLength={200} placeholder={t('e.g. Hives, swelling')} disabled={busy} />
          <div className="actions"><button className="button primary" disabled={busy}>{t('Add allergy')}</button></div></form>}
      </section>

      <section className="card"><h2>{t('Health issues')}</h2>
        {data.conditions.length === 0 ? <p className="muted">{t('No health issues recorded.')}</p> : <ul className="rows">{data.conditions.map((c) => <li key={c.id}>
          <span><strong>{c.name}</strong><SourceTag source={c.source} /><span className="muted">{c.icd10Code ? `${c.icd10Code} · ` : ''}{t('Since')}{' '}{dateOnly(c.since)}</span></span>
          <span className="row-end">{c.status === 'RESOLVED' && <span className="badge ok">{t('Resolved')}</span>}
            {canWrite && !c.source && (c.status === 'RESOLVED'
              ? <button className="button small" disabled={busy} onClick={() => mark('conditions', c.id, 'ACTIVE', 'Marked active again.')}>{t('Reactivate')}</button>
              : <button className="button small" disabled={busy} onClick={() => mark('conditions', c.id, 'RESOLVED', 'Marked resolved.')}>{t('Resolve')}</button>)}
            {canWrite && !c.source && <ConfirmButton disabled={busy} label={t('Error')} question={t('Entered in error? It leaves the record but stays in its history.')}
              confirmLabel={t('Mark in error')} onConfirm={() => mark('conditions', c.id, 'ENTERED_IN_ERROR', 'Entry removed.')} />}</span></li>)}</ul>}
        {canWrite && <form className="form" onSubmit={(event) => { event.preventDefault(); const el = event.currentTarget; const f = new FormData(el);
          void run(() => portalApi.recordCondition(patientId, { name: String(f.get('name')).trim(), icd10Code: String(f.get('icd')).trim(),
            onsetDate: String(f.get('onset')) || null }), t('Health issue added.'), el); }}>
          <label htmlFor="co-name">{t('Health issue')}</label><input id="co-name" name="name" maxLength={200} required placeholder={t('e.g. High blood pressure')} disabled={busy} />
          <div className="two-col"><div><label htmlFor="co-icd">{t('ICD-10 code')}{' '}<span className="muted inline">{t('optional')}</span></label><input id="co-icd" name="icd" maxLength={8} placeholder="e.g. I10" disabled={busy} /></div>
            <div><label htmlFor="co-onset">{t('Since')}{' '}<span className="muted inline">{t('optional')}</span></label><input id="co-onset" name="onset" type="date" max={todayInAddis()} disabled={busy} /></div></div>
          <div className="actions"><button className="button primary" disabled={busy}>{t('Add health issue')}</button></div></form>}
      </section>

      <section className="card wide-card"><h2>{t('Current medications')}</h2>
        {data.medications.length === 0 ? <p className="muted">{t('No current medications.')}</p> : <ul className="rows">{data.medications.map((m) => <li key={m.id}>
          <span><strong>{m.name} {m.dose}</strong><SourceTag source={m.source} /><span className="muted">{m.instructions}</span>
            <span className="muted">{m.prescribedBy}{' · '}{t('since')}{' '}{dateOnly(m.startedOn)} · {m.refillsLeft}{' '}{t('refill')}{m.refillsLeft === 1 ? '' : 's'}{' '}{t('left')}</span></span>
          <span className="row-end">{m.refillPending && <span className="badge warn">{t('Refill requested')}</span>}
            {canWrite && !m.source && <button className="button small" disabled={busy} onClick={() => mark('medications', m.id, 'STOPPED', 'Medication stopped.')}>{t('Stop')}</button>}
            {canWrite && !m.source && <ConfirmButton disabled={busy} label={t('Error')} question={t('Entered in error? It leaves the record but stays in its history.')}
              confirmLabel={t('Mark in error')} onConfirm={() => mark('medications', m.id, 'ENTERED_IN_ERROR', 'Entry removed.')} />}</span></li>)}</ul>}
        {canWrite && <form className="form" onSubmit={(event) => { event.preventDefault(); const el = event.currentTarget; const f = new FormData(el);
          void run(() => portalApi.prescribe(patientId, { name: String(f.get('name')).trim(), dose: String(f.get('dose')).trim(),
            instructions: String(f.get('instructions')).trim(), startedOn: String(f.get('started')), refills: Number(f.get('refills')) }), t('Medication prescribed.'), el); }}>
          <div className="two-col"><div><label htmlFor="me-name">{t('Medication')}</label><input id="me-name" name="name" maxLength={120} required placeholder={t('e.g. Amlodipine')} disabled={busy} /></div>
            <div><label htmlFor="me-dose">{t('Dose and form')}</label><input id="me-dose" name="dose" maxLength={80} required placeholder={t('e.g. 5 mg tablet')} disabled={busy} /></div></div>
          <label htmlFor="me-instr">{t('How to take it')}</label><input id="me-instr" name="instructions" maxLength={300} required placeholder={t('e.g. 1 tablet by mouth every morning')} disabled={busy} />
          <div className="two-col"><div><label htmlFor="me-start">{t('Start date')}</label><input id="me-start" name="started" type="date" required defaultValue={todayInAddis()} disabled={busy} /></div>
            <div><label htmlFor="me-refills">{t('Refills')}</label><input id="me-refills" name="refills" type="number" min={0} max={12} defaultValue={0} required disabled={busy} /></div></div>
          <div className="actions"><button className="button primary" disabled={busy}>{t('Prescribe')}</button></div></form>}
      </section>
      <PrescriptionPanel patientId={patientId} notify={notify} clinician
        medications={data.medications.filter((m) => !m.source).map((m) => ({ id: m.id, name: m.name, dose: m.dose, status: m.status, prescribedBy: m.prescribedBy }))} />
    </div>
  </div>;
}
