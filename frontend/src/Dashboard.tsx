import { useEffect, useState } from 'react';
import { api, type Appointment, type Page, type Patient, type Provider } from './api';

type LoadState<T> =
  | { status: 'loading' }
  | { status: 'error'; message: string }
  | { status: 'ready'; data: T };

function message(error: unknown): string {
  return error instanceof Error ? error.message : 'Something went wrong. Please try again.';
}

const dateTime = new Intl.DateTimeFormat('en', {
  timeZone: 'Africa/Addis_Ababa',
  dateStyle: 'medium',
  timeStyle: 'short',
});

export function Dashboard() {
  const [providers, setProviders] = useState<LoadState<Provider[]>>({ status: 'loading' });
  const [patients, setPatients] = useState<LoadState<Page<Patient>>>({ status: 'loading' });
  const [appointments, setAppointments] = useState<LoadState<Appointment[]>>({ status: 'loading' });
  const [providerId, setProviderId] = useState('');
  const [page, setPage] = useState(0);
  const [refresh, setRefresh] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    setProviders({ status: 'loading' });
    api.providers(controller.signal).then((data) => {
      setProviders({ status: 'ready', data });
      setProviderId((current) => data.some((provider) => provider.id === current) ? current : data[0]?.id ?? '');
    }).catch((error: unknown) => {
      if (!controller.signal.aborted) setProviders({ status: 'error', message: message(error) });
    });
    return () => controller.abort();
  }, [refresh]);

  useEffect(() => {
    const controller = new AbortController();
    setPatients({ status: 'loading' });
    api.patients(page, controller.signal).then((data) => {
      setPatients({ status: 'ready', data });
    }).catch((error: unknown) => {
      if (!controller.signal.aborted) setPatients({ status: 'error', message: message(error) });
    });
    return () => controller.abort();
  }, [page, refresh]);

  useEffect(() => {
    if (!providerId) {
      setAppointments({ status: 'ready', data: [] });
      return;
    }
    const controller = new AbortController();
    setAppointments({ status: 'loading' });
    api.appointments(providerId, controller.signal).then((data) => {
      setAppointments({ status: 'ready', data });
    }).catch((error: unknown) => {
      if (!controller.signal.aborted) setAppointments({ status: 'error', message: message(error) });
    });
    return () => controller.abort();
  }, [providerId, refresh]);

  const selectedProvider = providers.status === 'ready'
    ? providers.data.find((provider) => provider.id === providerId)
    : undefined;
  const upcoming = appointments.status === 'ready'
    ? appointments.data.filter((appointment) =>
        appointment.status === 'SCHEDULED' && new Date(appointment.startsAt).getTime() > Date.now())
    : [];

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="brand"><span className="brand-mark" aria-hidden="true">+</span><span>MyChart<small>CARE CONNECT</small></span></div>
        <div className="sidebar-section">WORKSPACE</div>
        <nav aria-label="Main navigation">
          <a className="nav-active" href="#overview"><span aria-hidden="true">▦</span> Overview</a>
          <a href="#appointments"><span aria-hidden="true">▣</span> Appointments</a>
          <a href="#patients"><span aria-hidden="true">♙</span> Patients</a>
        </nav>
        <div className="sidebar-note">
          <strong>Building better connections</strong>
          <p>A simpler way for care teams and patients to stay connected.</p>
        </div>
      </aside>

      <main id="overview">
        <div className="topbar"><span>Provider workspace <span className="topbar-separator">/</span> Overview</span><span className="prototype-label">LOCAL PROTOTYPE</span></div>
        <div className="content">
          <div className="notice" role="note"><strong>For development only.</strong> This legacy clinical dashboard is blocked until patient and staff permissions are implemented. Use synthetic data only.</div>
          <header className="page-heading">
            <div><p className="eyebrow">YOUR WORKSPACE</p><h1>Provider overview</h1><p className="subtitle">A little more clarity for your day of care.</p></div>
            <button className="button secondary" onClick={() => setRefresh((value) => value + 1)}>↻ <span>Refresh data</span></button>
          </header>

          <section className="welcome">
            <div><p className="welcome-eyebrow">CARE, CONNECTED</p><h2>{selectedProvider ? `Welcome, ${selectedProvider.displayName}` : 'Welcome to MyChart'}</h2><p>Keep track of your appointments and get an overview of patients in one place.</p></div>
            <div className="welcome-icon" aria-hidden="true">✚</div>
          </section>

          <div className="stats">
            <article className="stat"><span className="stat-icon mint" aria-hidden="true">▣</span><div><p>Upcoming appointments</p><strong>{appointments.status === 'ready' && providerId ? upcoming.length : '—'}</strong><small>For selected provider</small></div></article>
            <article className="stat"><span className="stat-icon blue" aria-hidden="true">♙</span><div><p>Patients in prototype</p><strong>{patients.status === 'ready' ? patients.data.totalElements : '—'}</strong><small>All local records</small></div></article>
            <article className="stat"><span className="stat-icon amber" aria-hidden="true">✚</span><div><p>Providers</p><strong>{providers.status === 'ready' ? providers.data.length : '—'}</strong><small>Available in local data</small></div></article>
          </div>

          <section id="appointments" className="panel">
            <div className="panel-heading">
              <div><p className="eyebrow">SCHEDULE</p><h2>Appointments</h2><p>Upcoming scheduled appointments in Ethiopia time.</p></div>
              <div className="select-wrap"><label htmlFor="provider">Provider</label><select id="provider" value={providerId} onChange={(event) => setProviderId(event.target.value)} disabled={providers.status !== 'ready' || providers.data.length === 0}><option value="" disabled>Select provider</option>{providers.status === 'ready' && providers.data.map((provider) => <option key={provider.id} value={provider.id}>{provider.displayName}</option>)}</select></div>
            </div>
            {providers.status === 'loading' && <p className="state" role="status">Loading providers…</p>}
            {providers.status === 'error' && <p className="state error" role="alert">{providers.message}</p>}
            {providers.status === 'ready' && providers.data.length === 0 && <p className="state">No providers yet. Add synthetic providers using the local API to see appointments here.</p>}
            {providers.status === 'ready' && providerId && appointments.status === 'loading' && <p className="state" role="status">Loading appointments…</p>}
            {providers.status === 'ready' && providerId && appointments.status === 'error' && <p className="state error" role="alert">{appointments.message}</p>}
            {providers.status === 'ready' && providerId && appointments.status === 'ready' && (
              upcoming.length === 0 ? <p className="state">No upcoming appointments for this provider.</p> :
                <div className="table-scroll"><table><thead><tr><th>Date and time</th><th>Patient ID</th><th>Status</th></tr></thead><tbody>
                  {upcoming.map((appointment) => <tr key={appointment.id}><td>{dateTime.format(new Date(appointment.startsAt))}</td><td className="identifier">{appointment.patientId}</td><td><span className="status">Scheduled</span></td></tr>)}
                </tbody></table></div>
            )}
          </section>

          <section id="patients" className="panel">
            <div className="panel-heading"><div><p className="eyebrow">LOCAL DATA</p><h2>Patients</h2><p>All patients in the local prototype; not filtered by provider.</p></div></div>
            {patients.status === 'loading' && <p className="state" role="status">Loading patients…</p>}
            {patients.status === 'error' && <p className="state error" role="alert">{patients.message}</p>}
            {patients.status === 'ready' && (
              patients.data.content.length === 0 ? <p className="state">No patients on this page. Add synthetic patients using the local API.</p> :
                <div className="table-scroll"><table><thead><tr><th>Patient</th><th>Date of birth</th><th>Patient ID</th></tr></thead><tbody>
                  {patients.data.content.map((patient) => <tr key={patient.id}><td><span className="patient-name"><span className="avatar" aria-hidden="true">{patient.givenName.slice(0, 1)}{patient.familyName.slice(0, 1)}</span>{patient.givenName} {patient.familyName}</span></td><td>{patient.dateOfBirth}</td><td className="identifier">{patient.id}</td></tr>)}
                </tbody></table></div>
            )}
            {patients.status === 'ready' && <div className="pagination"><span>Page {patients.data.page + 1} of {Math.max(1, patients.data.totalPages)}</span><div><button className="button secondary" disabled={page === 0} onClick={() => setPage((value) => value - 1)}>Previous</button><button className="button secondary" disabled={page + 1 >= patients.data.totalPages} onClick={() => setPage((value) => value + 1)}>Next</button></div></div>}
          </section>
          <footer>MyChart prototype · Built for better care connections</footer>
        </div>
      </main>
    </div>
  );
}
