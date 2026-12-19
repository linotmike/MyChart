import { FormEvent, useState } from 'react';
import { Icon, Logo } from './icons';
import './portal.css';

type Submit = (event: FormEvent<HTMLFormElement>, action: 'login' | 'apply') => void;

export function SignIn({ busy, error, notice, onSubmit }: { busy: boolean; error: string; notice: string; onSubmit: Submit }) {
  const [mode, setMode] = useState<'login' | 'apply'>('login');
  return <div className="portal signin-page">
    <div className="signin-hero">
      <div className="signin-brand"><Logo size={56} /><span>MyChart <b>Ethiopia</b></span></div>
      <p>Your health record, appointments, results and bills, in one place, at every participating clinic.</p>
    </div>
    <main className="signin-main">
      <section className="card signin-card" aria-labelledby="signin-title">
        {mode === 'login' ? <>
          <h1 id="signin-title">Log in</h1>
          {notice && <p className="banner ok-banner" role="status">{notice}</p>}
          {error && <p className="banner error" role="alert">{error}</p>}
          <form className="form" onSubmit={(event) => onSubmit(event, 'login')}>
            <label htmlFor="login-email">Email</label>
            <input id="login-email" name="email" type="email" autoComplete="username" maxLength={254} required disabled={busy} />
            <label htmlFor="login-password">Password</label>
            <input id="login-password" name="password" type="password" autoComplete="current-password" required disabled={busy} />
            <button className="button primary signin-submit" type="submit" disabled={busy}>{busy ? 'Logging in…' : 'Log in'}</button>
          </form>
          <div className="signin-links">
            <p>Forgot your password? Ask your clinic to send a new invitation link.</p>
            <p><strong>New to MyChart Ethiopia?</strong> Your clinic sends you a sign-up link by email after your visit.</p>
          </div>
        </> : <>
          <h1 id="signin-title">Apply as a doctor or clinic</h1>
          <p className="muted">A platform administrator reviews every application before you can log in.</p>
          {notice && <p className="banner ok-banner" role="status">{notice}</p>}
          {error && <p className="banner error" role="alert">{error}</p>}
          <form className="form" onSubmit={(event) => onSubmit(event, 'apply')}>
            <label htmlFor="apply-name">Name shown to patients</label>
            <input id="apply-name" name="displayName" maxLength={120} required disabled={busy} placeholder="Dr. Hana Tesfaye · Bole Family Clinic" />
            <label htmlFor="apply-email">Work email</label>
            <input id="apply-email" name="email" type="email" autoComplete="email" maxLength={254} required disabled={busy} />
            <label htmlFor="apply-password">Create a password</label>
            <input id="apply-password" name="password" type="password" autoComplete="new-password" minLength={12} maxLength={72} required disabled={busy} />
            <p className="hint">At least 12 characters.</p>
            <button className="button primary signin-submit" type="submit" disabled={busy}>{busy ? 'Submitting…' : 'Submit application'}</button>
          </form>
        </>}
      </section>
      <button className="link-button signin-switch" onClick={() => setMode(mode === 'login' ? 'apply' : 'login')}>
        {mode === 'login' ? 'Are you a doctor or clinic? Apply to join' : 'Back to log in'}<Icon name="chevron" size={18} />
      </button>
      <p className="signin-foot"><Icon name="shield" size={18} />Your information is protected under Ethiopia's Personal Data Protection Proclamation.</p>
    </main>
  </div>;
}
