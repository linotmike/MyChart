import { useEffect, useState } from 'react';
import { IdentityMatch, IdentitySide, identityApi } from '../api';
import { ConfirmButton, EmptyCard, Loading, PageTitle, dateOnly, errorText, shortDate } from './PatientPortal';

/**
 * Possible duplicate patients. Nothing is linked until an administrator decides. They see who each record says the
 * person is and where it came from, never clinical details.
 */
export function AdminIdentity({ notify }: { notify: (text: string) => void }) {
  const [pending, setPending] = useState<IdentityMatch[] | null>(null);
  const [decided, setDecided] = useState<IdentityMatch[]>([]);
  const [notes, setNotes] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [version, setVersion] = useState(0);
  useEffect(() => {
    const controller = new AbortController(); const s = controller.signal;
    Promise.all([identityApi.pending(s), identityApi.decided(s)]).then(([p, d]) => { setPending(p); setDecided(d); })
      .catch((failure: unknown) => { if (!s.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [version]);
  const decide = async (match: IdentityMatch, action: 'link' | 'dismiss' | 'unlink', done: string) => {
    setBusy(true); setError('');
    try { await identityApi.decide(match.id, action, notes[match.id] ?? ''); notify(done); setVersion((v) => v + 1); }
    catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  };

  return <div>
    <PageTitle back={false} title="Possible duplicate patients" icon="users" />
    <p className="muted">These records may be the same person. A matching Fayda number or the same name and birth date is not proof:
      check with the facilities or the patient before linking. Linking moves the newer record's entries into the existing record and
      can be undone.</p>
    {error && <div className="banner error" role="alert">{error}</div>}
    {pending === null ? (!error && <Loading />) : pending.length === 0
      ? <EmptyCard icon="users" title="Nothing to review" text="Possible duplicates from connected facilities appear here." />
      : <div className="stack">{pending.map((m) => <section key={m.id} className="card identity-match" data-testid="identity-match">
        <h2>{m.reason}</h2>
        <p className="muted">Found {shortDate(m.createdAt)}{m.faydaMatches ? ' · Fayda numbers match' : ''}</p>
        <div className="two-col"><SideCard title="Newer record" side={m.newer} /><SideCard title="Existing record" side={m.existing} /></div>
        <label htmlFor={`note-${m.id}`}>How you checked <span className="muted inline">kept with the decision</span></label>
        <input id={`note-${m.id}`} maxLength={300} value={notes[m.id] ?? ''} disabled={busy}
          onChange={(event) => setNotes((n) => ({ ...n, [m.id]: event.target.value }))} placeholder="e.g. Called the clinic; same Fayda card" />
        <div className="actions">
          <ConfirmButton className="button primary" disabled={busy} label="Same person" confirmLabel="Link records"
            question={`Link ${m.newer.givenName} ${m.newer.familyName} into the existing record?`}
            onConfirm={() => void decide(m, 'link', 'Records linked.')} />
          <button className="button" disabled={busy} onClick={() => void decide(m, 'dismiss', 'Kept as different people.')}>Different people</button>
        </div>
      </section>)}</div>}
    {decided.length > 0 && <section className="card"><h2>Recent decisions</h2><ul className="rows">{decided.map((m) => <li key={m.id}>
      <span><strong>{m.newer.givenName} {m.newer.familyName} · {m.status === 'LINKED' ? 'Linked' : m.status === 'UNLINKED' ? 'Link undone' : 'Different people'}</strong>
        <span className="muted">{m.reason}{m.decidedAt ? ` · ${shortDate(m.decidedAt)}` : ''}{m.decisionNote ? ` · ${m.decisionNote}` : ''}</span></span>
      {m.status === 'LINKED' && <span className="row-end"><ConfirmButton disabled={busy} label="Undo link" confirmLabel="Undo"
        question="Separate these records again? Every moved entry goes back." onConfirm={() => void decide(m, 'unlink', 'Link undone.')} /></span>}
    </li>)}</ul></section>}
  </div>;
}

function SideCard({ title, side }: { title: string; side: IdentitySide }) {
  const entries = Object.entries(side.entries);
  return <div className="identity-side">
    <h3>{title}</h3>
    <p><strong>{side.givenName} {side.familyName}</strong></p>
    <dl className="details">
      <div><dt>Born</dt><dd>{dateOnly(side.dateOfBirth)}</dd></div>
      <div><dt>Fayda</dt><dd>{side.nationalIdLast4 ? `•••• ${side.nationalIdLast4}` : 'Not given'}</dd></div>
      <div><dt>Phone</dt><dd>{side.phoneLast4 ? `•••• ${side.phoneLast4}` : 'Not given'}</dd></div>
      <div><dt>From</dt><dd>{side.registeredAt.join(', ')}</dd></div>
      <div><dt>MyChart account</dt><dd>{side.hasAccount ? 'Yes' : 'No'}</dd></div>
      <div><dt>Entries</dt><dd>{entries.length === 0 ? 'None' : entries.map(([k, n]) => `${n} ${k}`).join(', ')}</dd></div>
    </dl>
  </div>;
}
