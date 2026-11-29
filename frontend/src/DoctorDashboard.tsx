import { useEffect, useState } from 'react';
import { careApi, type DashboardAppointment, type DoctorDashboardData, type Page, type Provider, type ReviewItem } from './api';

export function DoctorDashboard({ provider, providers, chooseProvider, reviewed, chooseReviewed, highOnly,
  chooseHighOnly, onPatient, run, busy, refresh, fail }: {
  provider: Provider; providers: Provider[]; chooseProvider: (id: string) => void;
  reviewed: boolean; chooseReviewed: (value: boolean) => void;
  highOnly: boolean; chooseHighOnly: (value: boolean) => void;
  onPatient: (id: string) => void; run: (work: () => Promise<void>) => Promise<boolean>;
  busy: boolean; refresh: number; fail: (error: unknown) => void;
}) {
  const [page, setPage] = useState(0);
  const [data, setData] = useState<{ overview: DoctorDashboardData; items: Page<ReviewItem> } | null>(null);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    setData(null); setFailed(false);
    Promise.all([careApi.dashboard(provider.id, controller.signal),
      careApi.reviewItems(provider.id, reviewed, highOnly, page, controller.signal),
    ]).then(([overview, items]) => {
      if (!controller.signal.aborted) setData({ overview, items });
    }).catch((error: unknown) => {
      if (!controller.signal.aborted) { setFailed(true); fail(error); }
    });
    return () => controller.abort();
  }, [provider.id, reviewed, highOnly, page, refresh, fail]);

  function appointments(title: string, rows: DashboardAppointment[], description: string, expanded = false) {
    return <section className="panel">
      <div className="panel-heading"><div><h2>{title} ({rows.length})</h2><p>{description}</p></div></div>
      <details className="dashboard-details" open={expanded || undefined}>
        <summary>Show appointment details</summary>
        {rows.length === 0 && <p>No appointments in this section.</p>}
        {rows.map((row) => <article className="application-card" key={row.appointment.id}>
          <h3>{row.patientName}</h3>
          <p>{new Date(row.appointment.startsAt).toLocaleString()} ({row.appointment.status})</p>
          {row.lastChangedAt && <p>Latest change: {row.lastChange} at {new Date(row.lastChangedAt).toLocaleString()}</p>}
          <button className="button secondary" disabled={busy} onClick={() => onPatient(row.appointment.patientId)}>Open patient record</button>
        </article>)}
      </details>
    </section>;
  }

  return <section aria-label="Doctor review dashboard">
    <div className="panel-heading"><div><h2>Doctor dashboard: {provider.displayName}</h2>
      <p>Manual priorities organize review; they do not change record permissions or make clinical decisions.</p></div></div>
    {providers.length > 1 && <label>Dashboard doctor<select value={provider.id} disabled={busy}
      onChange={(event) => { chooseProvider(event.target.value); setPage(0); }}>
      {providers.map((doctor) => <option key={doctor.id} value={doctor.id}>{doctor.displayName}</option>)}
    </select></label>}
    <section className="panel">
      <div className="panel-heading"><div><h2>Flagged items for review</h2>
        <p>High-priority items appear first. Doctors and staff assigned to this doctor/patient can complete review.</p></div></div>
      <div className="onboarding-form">
        <label>Review queue<select value={reviewed ? 'reviewed' : 'open'} disabled={busy} onChange={(event) => {
          chooseReviewed(event.target.value === 'reviewed'); setPage(0);
        }}><option value="open">Needs review</option><option value="reviewed">Reviewed</option></select></label>
        <label className="checkbox-label"><input type="checkbox" checked={highOnly} disabled={busy} onChange={(event) => {
          chooseHighOnly(event.target.checked); setPage(0);
        }} />High priority only</label>
      </div>
      {!data ? <p className="state" role="status">{failed ? 'Dashboard unavailable. Refresh to retry.' : 'Loading dashboard...'}</p> : <>
        {data.items.content.length === 0 && <p className="state">No matching review items.</p>}
        {data.items.content.map((item) => <article className="application-card" key={item.id}>
          <h3>{item.priority}: {item.summary}</h3>
          <p>{item.patientName} | Flagged by {item.createdBy} at {new Date(item.createdAt).toLocaleString()}</p>
          {item.details && <details><summary>Staff context</summary><p>{item.details}</p></details>}
          {item.reviewedAt && <p>Reviewed by {item.reviewedBy} at {new Date(item.reviewedAt).toLocaleString()}</p>}
          <div className="dashboard-actions">
            <button className="button secondary" disabled={busy} onClick={() => onPatient(item.patientId)}>Open patient record</button>
            {!item.reviewedAt && <button className="button secondary" disabled={busy} onClick={() => void run(() => careApi.review(item.id))}>Mark reviewed</button>}
          </div>
        </article>)}
        <div className="pagination"><span>{data.items.totalElements} items | Page {page + 1} of {Math.max(1, data.items.totalPages)}</span><div>
          <button className="button secondary" disabled={busy || page === 0} onClick={() => setPage(page - 1)}>Previous review items</button>
          <button className="button secondary" disabled={busy || page + 1 >= data.items.totalPages} onClick={() => setPage(page + 1)}>Next review items</button>
        </div></div>
      </>}
    </section>
    {data && <>
      {appointments("Today's appointments", data.overview.today, `Calendar date ${data.overview.date} in ${data.overview.timeZone}. Times below use your device timezone.`, true)}
      {appointments('Upcoming appointments', data.overview.upcoming, `After today through ${data.overview.upcomingThrough}, in ${data.overview.timeZone}.`)}
      {appointments('Recent cancellations and reschedules', data.overview.recentChanges,
        'Latest change per appointment in the last seven days; earlier change history is not recorded here.')}
    </>}
  </section>;
}
