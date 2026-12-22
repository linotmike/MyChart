import { FormEvent, useEffect, useId, useState } from 'react';
import { Appointment, Page, Provider, ReviewItem, ReviewPriority, careApi } from '../api';
import { Loading, errorText, shortDate, time } from './PatientPortal';

export function DoctorReviewQueue({ provider, openChart, notify }: {
  provider: Provider; openChart: (id: string) => void; notify: (text: string) => void;
}) {
  const id = useId();
  const [reviewed, setReviewed] = useState(false);
  const [highOnly, setHighOnly] = useState(false);
  const [page, setPage] = useState(0);
  const [items, setItems] = useState<Page<ReviewItem> | null>(null);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    setItems(null); setError('');
    careApi.reviewItems(provider.id, reviewed, highOnly, page, controller.signal).then((value) => {
      if (!controller.signal.aborted) setItems(value);
    }).catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [provider.id, reviewed, highOnly, page, version]);

  async function complete(id: string) {
    setBusy(true); setError('');
    try {
      await careApi.review(id);
      notify('Item marked reviewed.');
      if (items?.content.length === 1 && page > 0) setPage(page - 1);
      else setVersion((v) => v + 1);
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }

  return <section className="card" aria-label="Doctor review queue">
    <h2>Flagged items for review</h2>
    <p className="muted">Manual priorities organize work; they do not make clinical decisions. Only this doctor's assigned patients are shown.</p>
    <div className="form two-col">
      <div><label htmlFor={`${id}-filter`}>Review queue</label><select id={`${id}-filter`} value={reviewed ? 'reviewed' : 'open'} disabled={busy} onChange={(event) => {
        setReviewed(event.target.value === 'reviewed'); setPage(0);
      }}><option value="open">Needs review</option><option value="reviewed">Reviewed</option></select></div>
      <label><input type="checkbox" checked={highOnly} disabled={busy} onChange={(event) => {
        setHighOnly(event.target.checked); setPage(0);
      }} />High priority only</label>
    </div>
    {error && <div className="banner error" role="alert">{error}<button className="link-button" disabled={busy}
      onClick={() => setVersion((v) => v + 1)}>Try again</button></div>}
    {!items ? (!error && <Loading />) : <>
      {items.content.length === 0 && <p className="muted">No matching review items.</p>}
      <ul className="rows">{items.content.map((item) => <li key={item.id}>
        <div className="grow">
          <strong><span className={`badge ${item.priority === 'HIGH' ? 'warn' : ''}`}>{item.priority}</span> {item.summary}</strong>
          <p><button className="link-button" disabled={busy} onClick={() => openChart(item.patientId)}>{item.patientName}</button></p>
          <p className="muted">Flagged by {item.createdBy} · {shortDate(item.createdAt)} {time(item.createdAt)}</p>
          {item.details && <details><summary>Staff context</summary><p>{item.details}</p></details>}
          {item.reviewedAt && <p className="muted">Reviewed by {item.reviewedBy} · {shortDate(item.reviewedAt)} {time(item.reviewedAt)}</p>}
        </div>
        {!item.reviewedAt && <button className="button small" disabled={busy} onClick={() => void complete(item.id)}>Mark reviewed</button>}
      </li>)}</ul>
      <div className="actions">
        <button className="button small" disabled={busy || page === 0} onClick={() => setPage(page - 1)}>Previous review items</button>
        <span>{items.totalElements} items · Page {page + 1} of {Math.max(1, items.totalPages)}</span>
        <button className="button small" disabled={busy || page + 1 >= items.totalPages} onClick={() => setPage(page + 1)}>Next review items</button>
      </div>
    </>}
  </section>;
}

export function ReviewFlagForm({ patientId, provider, appointments, onSaved }: {
  patientId: string; provider: Provider; appointments: Appointment[]; onSaved: () => void;
}) {
  const id = useId();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const values = new FormData(form);
    const priority: ReviewPriority = values.get('priority') === 'HIGH' ? 'HIGH' : 'NORMAL';
    setBusy(true); setError('');
    try {
      await careApi.flagReview(provider.id, patientId, priority,
        String(values.get('summary')).trim(), String(values.get('details')).trim(),
        String(values.get('appointment')) || null);
      form.reset(); onSaved();
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }
  return <section className="card"><h2>Flag for {provider.displayName}</h2>
    <p className="muted">Add scheduling or staff context for review. This does not change record permissions.</p>
    <form className="form" onSubmit={(event) => void submit(event)}>
      <div><label htmlFor={`${id}-priority`}>Priority</label><select id={`${id}-priority`} name="priority" disabled={busy}><option value="NORMAL">Normal</option><option value="HIGH">High</option></select></div>
      <div><label htmlFor={`${id}-summary`}>Summary</label><input id={`${id}-summary`} name="summary" required maxLength={240} disabled={busy} /></div>
      <div><label htmlFor={`${id}-details`}>Staff context</label><textarea id={`${id}-details`} name="details" rows={3} maxLength={1000} disabled={busy} /></div>
      <div><label htmlFor={`${id}-appointment`}>Related appointment</label><select id={`${id}-appointment`} name="appointment" disabled={busy}><option value="">None</option>
        {appointments.filter((a) => a.providerId === provider.id).map((a) => <option key={a.id} value={a.id}>
          {shortDate(a.startsAt)} {time(a.startsAt)} · {a.status}
        </option>)}
      </select></div>
      {error && <p className="field-error" role="alert">{error}</p>}
      <button className="button primary" disabled={busy}>{busy ? 'Saving...' : 'Flag item'}</button>
    </form>
  </section>;
}
