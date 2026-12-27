import { FormEvent, useEffect, useState } from 'react';
import { AuditQuery, AuditRow, auditApi } from '../api';
import { Loading, PageTitle, errorText } from './PatientPortal';

// Platform administrators investigate the whole access log: record access, sign-ins and administrative changes.

const ACTIONS: [string, string][] = [
  ['SIGN_IN', 'Sign-in'], ['SIGN_IN_LOCKED', 'Sign-in while locked'], ['SIGN_OUT', 'Sign-out'],
  ['TWO_STEP_VERIFY', 'Two-step code'], ['TWO_STEP_ENABLE', 'Two-step turned on'], ['TWO_STEP_DISABLE', 'Two-step turned off'],
  ['PASSWORD_RESET_REQUEST', 'Password reset requested'], ['PASSWORD_RESET', 'Password reset'],
  ['SESSION_END', 'Device signed out'], ['SESSION_END_OTHERS', 'Signed out everywhere else'],
  ['SESSION_ENDED_ACCOUNT_DISABLED', 'Disabled account signed out'],
  ['PROVIDER_APPLICATION_APPROVE', 'Doctor application approved'], ['PROVIDER_APPLICATION_DENY', 'Doctor application denied'],
  ['FACILITY_CREATE', 'Facility added'], ['FACILITY_UPDATE', 'Facility changed'], ['FACILITY_STATUS_UPDATE', 'Facility status changed'],
  ['FACILITY_CONNECTION_UPDATE', 'Facility record system changed'], ['FACILITY_CAPABILITY_UPDATE', 'Facility workflows changed'],
  ['INTEGRATION_KEY_ISSUE', 'Connection key issued'], ['INTEGRATION_KEY_REVOKE', 'Connection key revoked'],
  ['ORGANIZATION_CREATE', 'Organization added'], ['ORGANIZATION_UPDATE', 'Organization changed'],
  ['ORGANIZATION_STATUS_UPDATE', 'Organization status changed'], ['ORGANIZATION_MEMBER_ADD', 'Member added'],
  ['ORGANIZATION_MEMBER_ROLE', 'Member role changed'], ['ORGANIZATION_MEMBER_REMOVE', 'Member removed'],
  ['FACILITY_MOVE', 'Facility moved'], ['FACILITY_CONTACT_UPDATE', 'Facility contact changed'],
  ['IDENTITY_LINK', 'Records linked'], ['IDENTITY_UNLINK', 'Records unlinked'], ['IDENTITY_DISMISS', 'Duplicate dismissed'],
  ['PATIENT_VIEW', 'Patient record opened'], ['PATIENT_LIST', 'Patient list viewed'],
  ['AUDIT_SEARCH', 'Access log searched'], ['AUDIT_EXPORT', 'Access log exported'],
  ['TEST_LAB_INITIALIZE', 'Test Lab starter data initialized'], ['TEST_LAB_CREDENTIALS', 'Test logins revealed'],
  ['TEST_LAB_RETIRE', 'Synthetic clinic retired'], ['TEST_LAB_RESET', 'Fresh synthetic clinic created'],
];
const label = (action: string) => ACTIONS.find(([id]) => id === action)?.[1] ?? action.replace(/_/g, ' ').toLowerCase();
const when = (iso: string) => new Intl.DateTimeFormat('en-US', {
  dateStyle: 'medium', timeStyle: 'medium', timeZone: 'Africa/Addis_Ababa',
}).format(new Date(iso));
// Date inputs are days in Addis Ababa (UTC+3): from the start of the first day to the end of the last.
const dayStart = (day: string) => (day ? new Date(`${day}T00:00:00+03:00`).toISOString() : undefined);
const dayEnd = (day: string) => (day ? new Date(new Date(`${day}T00:00:00+03:00`).getTime() + 86_400_000).toISOString() : undefined);

export function AdminAudit() {
  const [query, setQuery] = useState<AuditQuery>({});
  const [page, setPage] = useState(0);
  const [result, setResult] = useState<{ content: AuditRow[]; totalPages: number; totalElements: number } | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    setResult(null); setError('');
    auditApi.search(query, page, controller.signal).then(setResult)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [query, page]);

  function apply(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const f = new FormData(event.currentTarget);
    const value = (name: string) => String(f.get(name) ?? '').trim();
    setPage(0);
    setQuery({ from: dayStart(value('from')), to: dayEnd(value('to')), actor: value('actor') || undefined,
      patient: value('patient') || undefined, action: value('action') || undefined, outcome: value('outcome') || undefined });
  }

  return <div>
    <PageTitle back={false} title="Audit log" icon="shield" />
    <p className="muted">Every record access, sign-in and administrative change. Searching and exporting are recorded here too.
      Dates are Addis Ababa time.</p>
    <section className="card"><form className="form audit-filters" onSubmit={apply}>
      <div className="two-col"><div><label htmlFor="au-from">From</label><input id="au-from" name="from" type="date" /></div>
        <div><label htmlFor="au-to">To</label><input id="au-to" name="to" type="date" /></div></div>
      <div className="two-col"><div><label htmlFor="au-actor">Account email</label><input id="au-actor" name="actor" type="email" maxLength={254} /></div>
        <div><label htmlFor="au-patient">Patient ID</label><input id="au-patient" name="patient" maxLength={36}
          pattern="[0-9a-fA-F-]{36}" title="The patient's ID, as shown in the clinic portal" /></div></div>
      <div className="two-col"><div><label htmlFor="au-action">Event</label><select id="au-action" name="action" defaultValue="">
        <option value="">All events</option>{ACTIONS.map(([id, text]) => <option key={id} value={id}>{text}</option>)}</select></div>
        <div><label htmlFor="au-outcome">Outcome</label><select id="au-outcome" name="outcome" defaultValue="">
          <option value="">Allowed and denied</option><option value="ALLOWED">Allowed</option><option value="DENIED">Denied</option></select></div></div>
      <div className="actions"><button className="button primary">Search</button>
        <a className="button" href={auditApi.exportUrl(query)} download data-testid="audit-export">Export these results (CSV)</a></div>
    </form></section>
    {error && <div className="banner error" role="alert">{error}</div>}
    {!result ? (!error && <Loading />) : <section className="card">
      <h2>{result.totalElements} {result.totalElements === 1 ? 'event' : 'events'}</h2>
      {result.content.length === 0 ? <p className="muted">Nothing matches these filters.</p>
        : <div className="table-scroll" tabIndex={0} role="region" aria-label="Audit events"><table className="entry-table audit-table"><thead><tr><th scope="col">When</th><th scope="col">Event</th><th scope="col">Outcome</th>
          <th scope="col">Account</th><th scope="col">Patient</th><th scope="col">Item</th><th scope="col">IP address</th></tr></thead>
          <tbody>{result.content.map((row) => <tr key={row.id} data-testid="audit-row">
            <td>{when(row.occurredAt)}</td><td>{label(row.action)}</td>
            <td><span className={`badge ${row.outcome === 'DENIED' ? 'danger' : 'ok'}`}>{row.outcome === 'DENIED' ? 'Denied' : 'Allowed'}</span></td>
            <td>{row.actorEmail ?? '—'}{row.actorRole ? <span className="muted"> {row.actorRole.toLowerCase()}</span> : null}</td>
            <td className="muted">{row.patientId ? row.patientId.slice(0, 8) : '—'}</td>
            <td className="muted">{row.resourceId ? row.resourceId.slice(0, 8) : '—'}</td><td className="muted">{row.clientIp ?? '—'}</td>
          </tr>)}</tbody></table></div>}
      {result.totalPages > 1 && <div className="actions">
        <button className="button" disabled={page === 0} onClick={() => setPage(page - 1)}>Newer</button>
        <span className="muted">Page {page + 1} of {result.totalPages}</span>
        <button className="button" disabled={page + 1 >= result.totalPages} onClick={() => setPage(page + 1)}>Older</button></div>}
    </section>}
  </div>;
}
