import { useEffect, useState } from 'react';
import { SignedInSession, sessionsApi } from '../api';
import { dateLocale, t } from '../i18n';

const when = (iso: string) => new Intl.DateTimeFormat(dateLocale(), {
  dateStyle: 'medium', timeStyle: 'short', timeZone: 'Africa/Addis_Ababa',
}).format(new Date(iso));

/** Where this person is signed in, with a way to sign out any other device. */
export function SignedInSessions({ notify }: { notify: (text: string) => void }) {
  const [sessions, setSessions] = useState<SignedInSession[] | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [version, setVersion] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    sessionsApi.list(controller.signal).then(setSessions)
      .catch(() => { if (!controller.signal.aborted) setError(t('Your signed-in devices could not be loaded.')); });
    return () => controller.abort();
  }, [version]);

  const act = async (work: () => Promise<unknown>, done: string) => {
    setBusy(true); setError('');
    try { await work(); notify(done); setVersion((v) => v + 1); }
    catch { setError(t('That did not work. Try again.')); }
    finally { setBusy(false); }
  };
  const others = (sessions ?? []).filter((s) => !s.current);

  return <section className="card" data-testid="signed-in-sessions">
    <h2>{t("Where you're signed in")}</h2>
    <p className="muted">{t("If you see a device you don't recognize, sign it out and change your password.")}</p>
    {error && <div className="banner error" role="alert">{error}</div>}
    {sessions && <ul className="rows">{sessions.map((s) => <li key={s.id} data-testid="signed-in-session">
      <span><strong>{s.device}</strong>{s.current && <span className="badge ok">{t('This device')}</span>}
        <span className="muted">{t('Signed in {date}', { date: when(s.signedInAt) })} · {t('Last active {date}', { date: when(s.lastSeenAt) })} · {s.ipAddress}</span></span>
      {!s.current && <span className="row-end"><button className="button small" disabled={busy}
        onClick={() => void act(() => sessionsApi.end(s.id), t('{device} signed out.', { device: s.device }))}>{t('Sign out')}</button></span>}
    </li>)}</ul>}
    {others.length > 0 && <div className="actions"><button className="button" disabled={busy}
      onClick={() => void act(() => sessionsApi.endOthers(), t('Signed out everywhere else.'))}>{t('Sign out everywhere else')}</button></div>}
  </section>;
}
