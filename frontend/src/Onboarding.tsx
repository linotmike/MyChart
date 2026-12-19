import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { ApiError, careApi, onboardingApi, type ApplicationStatus, type Page, type ProviderApplication, type Session } from './api';
import { CareWorkspace } from './CareWorkspace';
import { ClinicPortal } from './portal/ClinicPortal';
import { PatientPortal } from './portal/PatientPortal';
import { SignIn } from './portal/SignIn';

function readInvitation(): string | null {
  const token = new URLSearchParams(window.location.hash.slice(1)).get('invite');
  if (token !== null) {
    window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search);
  }
  return token;
}
let pendingInvitation = readInvitation();

function message(error: unknown): string {
  return error instanceof Error ? error.message : 'Something went wrong. Please try again.';
}

function ReviewPanel({ expired }: { expired: () => void }) {
  const [status, setStatus] = useState<ApplicationStatus>('PENDING');
  const [page, setPage] = useState(0);
  const [data, setData] = useState<Page<ProviderApplication> | null>(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState('');
  const [reasons, setReasons] = useState<Record<string, string>>({});
  const [refresh, setRefresh] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setData(null);
    onboardingApi.applications(status, page, controller.signal).then(setData).catch((failure: unknown) => {
      if (controller.signal.aborted) return;
      if (failure instanceof ApiError && failure.status === 401) expired();
      else setError(message(failure));
    }).finally(() => {
      if (!controller.signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [status, page, refresh, expired]);

  async function review(application: ProviderApplication, decision: 'approve' | 'deny') {
    setBusy(application.id);
    setError('');
    try {
      if (decision === 'approve') await onboardingApi.approve(application.id);
      else await onboardingApi.deny(application.id, reasons[application.id]?.trim() ?? '');
      setReasons({});
      setRefresh((value) => value + 1);
    } catch (failure) {
      if (failure instanceof ApiError && failure.status === 401) expired();
      else {
        setError(message(failure));
        if (failure instanceof ApiError && failure.status === 409) setRefresh((value) => value + 1);
      }
    } finally {
      setBusy('');
    }
  }

  return (
    <section className="panel" aria-label="Provider application review">
      <div className="panel-heading">
        <div><h2>Provider applications</h2><p>Review synthetic applicants. Approval does not verify medical credentials.</p></div>
        <div className="select-wrap">
          <label htmlFor="application-status">Status</label>
          <select id="application-status" value={status} disabled={!!busy} onChange={(event) => {
            setStatus(event.target.value as ApplicationStatus); setPage(0); setError('');
          }}>
            <option value="PENDING">Pending</option><option value="APPROVED">Approved</option><option value="DENIED">Denied</option>
          </select>
        </div>
      </div>
      {error && <p className="state error" role="alert">{error}</p>}
      {loading && <p className="state" role="status">Loading applications...</p>}
      {!loading && data && data.content.length === 0 && <p className="state">No {status.toLowerCase()} applications on this page.</p>}
      {!loading && data && data.content.map((application) => (
        <article key={application.id} className="application-card">
          <h3>{application.displayName}</h3>
          <p>{application.email}</p>
          <p className="identifier">Application: {application.id}</p>
          <p>Status: {application.status}</p>
          {application.reviewedAt && <p>Reviewed by {application.reviewedBy} at {new Date(application.reviewedAt).toLocaleString()}</p>}
          {application.denialReason && <p>Denial reason: {application.denialReason}</p>}
          {application.status === 'PENDING' && (
            <div className="review-actions">
              <button className="button secondary" disabled={!!busy} onClick={() => void review(application, 'approve')}>Approve {application.displayName}</button>
              <label htmlFor={`reason-${application.id}`}>Denial reason (required to deny)</label>
              <input id={`reason-${application.id}`} maxLength={500} value={reasons[application.id] ?? ''} disabled={!!busy}
                onChange={(event) => setReasons((current) => ({ ...current, [application.id]: event.target.value }))} />
              <button className="button secondary" disabled={!!busy || !reasons[application.id]?.trim()} onClick={() => void review(application, 'deny')}>Deny {application.displayName}</button>
              {busy === application.id && <p role="status">Saving decision...</p>}
            </div>
          )}
        </article>
      ))}
      <div className="pagination">
        <span>{data ? `Page ${page + 1} of ${Math.max(1, data.totalPages)}` : ''}</span>
        <div>
          <button className="button secondary" disabled={loading || !!busy} onClick={() => { setError(''); setRefresh((value) => value + 1); }}>Refresh</button>
          <button className="button secondary" disabled={page === 0 || loading || !!busy} onClick={() => setPage((value) => value - 1)}>Previous</button>
          <button className="button secondary" disabled={!data || page + 1 >= data.totalPages || loading || !!busy} onClick={() => setPage((value) => value + 1)}>Next</button>
        </div>
      </div>
    </section>
  );
}

export function Onboarding() {
  const [invitation, setInvitation] = useState<string | null>(pendingInvitation);
  const [session, setSession] = useState<Session | null>(null);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [refresh, setRefresh] = useState(0);
  const expired = useCallback(() => {
    setSession(null); setNotice('Your session expired. Sign in again.');
  }, []);

  useEffect(() => {
    const receive = () => {
      const token = readInvitation();
      if (token !== null) { pendingInvitation = token; setInvitation(token); }
    };
    window.addEventListener('hashchange', receive);
    return () => window.removeEventListener('hashchange', receive);
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    onboardingApi.session(controller.signal).then(setSession).catch((failure: unknown) => {
      if (!controller.signal.aborted) setError(message(failure));
    }).finally(() => {
      if (!controller.signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [refresh]);

  async function submit(event: FormEvent<HTMLFormElement>, action: 'login' | 'apply') {
    event.preventDefault();
    const form = event.currentTarget;
    const fields = new FormData(form);
    const email = String(fields.get('email')).trim();
    const password = String(fields.get('password'));
    setBusy(true); setError(''); setNotice('');
    try {
      if (action === 'login') {
        await onboardingApi.login(email, password);
        const current = await onboardingApi.session(new AbortController().signal);
        if (!current) throw new Error('The session could not be confirmed. Please sign in again.');
        setSession(current);
      } else {
        const application = await onboardingApi.apply(email, password, String(fields.get('displayName')).trim());
        setNotice(`Application ${application.id} submitted. Login is disabled until administrator approval.`);
      }
    } catch (failure) {
      setError(message(failure));
    } finally {
      form.reset(); setBusy(false);
    }
  }

  async function logout() {
    setBusy(true); setError('');
    try {
      await onboardingApi.logout();
      setSession(null); setNotice('Signed out.');
    } catch (failure) {
      setError(message(failure));
    } finally {
      setBusy(false);
    }
  }

  async function accept(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const fields = new FormData(form);
    setBusy(true); setError(''); setNotice('');
    try {
      if (!invitation || !/^[A-Za-z0-9_-]{43}$/.test(invitation)) throw new Error('This invitation link is malformed. Request a new invitation.');
      await careApi.accept(invitation, String(fields.get('email')).trim(), String(fields.get('password')));
      pendingInvitation = null; setInvitation(null);
      setNotice('Invitation accepted. Sign in to access your care workspace.');
      setRefresh((current) => current + 1);
    } catch (failure) {
      setError(message(failure));
    } finally { form.reset(); setBusy(false); }
  }

  if (!loading && invitation === null) {
    if (session?.roles.includes('ROLE_PATIENT')) return <PatientPortal session={session} onSignOut={() => void logout()} />;
    if (session) return <ClinicPortal key={session.email} session={session} onSignOut={() => void logout()} />;
    if (!session) return <SignIn busy={busy} error={error} notice={notice} onSubmit={(event, action) => void submit(event, action)} />;
  }

  return (
    <main>
      <div className="topbar"><strong>MyChart | Care connections</strong><span className="prototype-label">LOCAL PROTOTYPE</span></div>
      <div className="content onboarding-content">
        <div className="notice" role="note"><strong>Synthetic data only.</strong> Local care access is permission-scoped. Invitations require privately configured SMTP. Swagger and non-local access remain blocked; this is not production medical-credential verification.</div>
        <header className="page-heading"><div><p className="eyebrow">ETHIOPIA-FOCUSED CARE</p><h1>Care connections</h1><p className="subtitle">Providers, assigned staff, and invited patients share a scoped care workspace.</p></div>
          {session && <button className="button secondary" disabled={busy} onClick={() => void logout()}>Sign out</button>}
        </header>
        {error && <div className="state error" role="alert">{error}<button className="button secondary" disabled={busy || loading} onClick={() => { setError(''); setRefresh((value) => value + 1); }}>Retry session check</button></div>}
        {notice && <p className="state" role="status">{notice}</p>}
        {invitation !== null && <section className="panel">
          <div className="panel-heading"><div><h2>Accept your invitation</h2>
            <p>Enter the email that received this link. For an existing account, use its current password; this is not a password reset.
              {session && ' Sign out first if you are signed in to a different account.'}</p></div></div>
          <form className="onboarding-form" onSubmit={(event) => void accept(event)}>
            <label htmlFor="invite-email">Invitation email</label><input id="invite-email" name="email" type="email" maxLength={254} autoComplete="email" required disabled={busy} />
            <label htmlFor="invite-password">Account password</label><input id="invite-password" name="password" type="password" minLength={12} maxLength={72} autoComplete="off" required disabled={busy} />
            <p>For a new account, choose at least 12 characters, up to 72 UTF-8 bytes. Do not reuse a real password.</p>
            <button className="button secondary" disabled={busy}>Accept invitation</button>
            <button className="button secondary" type="button" disabled={busy} onClick={() => {
              pendingInvitation = null; setInvitation(null); setError('');
            }}>Dismiss invitation</button>
          </form>
        </section>}
        {loading ? <p className="state" role="status">Checking session...</p> : session ? (
          <>
            <p>Signed in as {session.email}</p>
            {session.roles.includes('ROLE_PLATFORM_ADMIN') ? <ReviewPanel expired={expired} />
              : <CareWorkspace key={session.email} session={session} expired={expired} />}
          </>
        ) : (
          <div className="onboarding-grid">
            <section className="panel">
              <div className="panel-heading"><div><h2>Sign in</h2><p>Provider applications must be approved before login.</p></div></div>
              <form className="onboarding-form" onSubmit={(event) => void submit(event, 'login')}>
                <label htmlFor="login-email">Email</label><input id="login-email" name="email" type="email" autoComplete="username" maxLength={254} required disabled={busy} />
                <label htmlFor="login-password">Password</label><input id="login-password" name="password" type="password" autoComplete="current-password" required disabled={busy} />
                <button className="button secondary" type="submit" disabled={busy}>Sign in</button>
              </form>
            </section>
            <section className="panel">
              <div className="panel-heading"><div><h2>Apply as a provider</h2><p>A platform administrator reviews every application.</p></div></div>
              <form className="onboarding-form" onSubmit={(event) => void submit(event, 'apply')}>
                <label htmlFor="apply-name">Provider display name</label><input id="apply-name" name="displayName" maxLength={120} required disabled={busy} />
                <label htmlFor="apply-email">Email</label><input id="apply-email" name="email" type="email" autoComplete="email" maxLength={254} required disabled={busy} />
                <label htmlFor="apply-password">Password</label><input id="apply-password" name="password" type="password" autoComplete="new-password" minLength={12} maxLength={72} required disabled={busy} />
                <p>Use 12 or more characters, up to 72 UTF-8 bytes. Use a synthetic password, not one from another account.</p>
                <button className="button secondary" type="submit" disabled={busy}>Submit application</button>
              </form>
            </section>
          </div>
        )}
        <footer>MyChart prototype | Care-team messaging is a separate future milestone</footer>
      </div>
    </main>
  );
}
