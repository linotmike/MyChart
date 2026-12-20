import { FormEvent, useState } from 'react';
import { Icon } from './icons';
import { AccountFrame, Messages } from './AccountScreens';
import { t } from '../i18n';

export type SignInAction = 'login' | 'apply' | 'forgot';
type Submit = (event: FormEvent<HTMLFormElement>, action: SignInAction) => void;

export function SignIn({ busy, error, notice, onSubmit }: { busy: boolean; error: string; notice: string; onSubmit: Submit }) {
  const [mode, setMode] = useState<SignInAction>('login');
  const switchTo = (next: SignInAction) => setMode(next);

  if (mode === 'forgot') {
    return <AccountFrame title={t('Reset your password')} below={<button className="link-button signin-switch" onClick={() => switchTo('login')}>
      {t('Back to log in')}<Icon name="chevron" size={18} /></button>}>
      <p className="muted">{t('Enter your email address. If it belongs to an account, we\'ll send a link to choose a new password.')}</p>
      <Messages error={error} notice={notice} />
      <form className="form" onSubmit={(event) => onSubmit(event, 'forgot')}>
        <label htmlFor="forgot-email">{t('Email')}</label>
        <input id="forgot-email" name="email" type="email" autoComplete="username" maxLength={254} required disabled={busy} />
        <button className="button primary signin-submit" type="submit" disabled={busy}>{busy ? 'Sending…' : 'Send reset link'}</button>
      </form>
    </AccountFrame>;
  }

  if (mode === 'apply') {
    return <AccountFrame title={t('Apply as a doctor or clinic')} below={<button className="link-button signin-switch" onClick={() => switchTo('login')}>
      {t('Back to log in')}<Icon name="chevron" size={18} /></button>}>
      <p className="muted">{t('A platform administrator reviews every application before you can log in.')}</p>
      <Messages error={error} notice={notice} />
      <form className="form" onSubmit={(event) => onSubmit(event, 'apply')}>
        <label htmlFor="apply-name">{t('Name shown to patients')}</label>
        <input id="apply-name" name="displayName" maxLength={120} required disabled={busy} placeholder="Dr. Hana Tesfaye · Bole Family Clinic" />
        <label htmlFor="apply-email">{t('Work email')}</label>
        <input id="apply-email" name="email" type="email" autoComplete="email" maxLength={254} required disabled={busy} />
        <label htmlFor="apply-password">{t('Create a password')}</label>
        <input id="apply-password" name="password" type="password" autoComplete="new-password" minLength={12} maxLength={72} required disabled={busy} />
        <p className="hint">{t('At least 12 characters.')}</p>
        <button className="button primary signin-submit" type="submit" disabled={busy}>{busy ? 'Submitting…' : 'Submit application'}</button>
      </form>
    </AccountFrame>;
  }

  return <AccountFrame title={t('Log in')} below={<button className="link-button signin-switch" onClick={() => switchTo('apply')}>
    {t('Are you a doctor or clinic? Apply to join')}<Icon name="chevron" size={18} /></button>}>
    <Messages error={error} notice={notice} />
    <form className="form" onSubmit={(event) => onSubmit(event, 'login')}>
      <label htmlFor="login-email">{t('Email')}</label>
      <input id="login-email" name="email" type="email" autoComplete="username" maxLength={254} required disabled={busy} />
      <label htmlFor="login-password">{t('Password')}</label>
      <input id="login-password" name="password" type="password" autoComplete="current-password" required disabled={busy} />
      <button className="button primary signin-submit" type="submit" disabled={busy}>{busy ? 'Logging in…' : 'Log in'}</button>
    </form>
    <div className="signin-links">
      <button className="link-button" type="button" onClick={() => switchTo('forgot')}>{t('Forgot your password?')}</button>
      <p><strong>{t('New to MyChart Ethiopia?')}</strong> {t('Your clinic sends you a sign-up link by email after your visit.')}</p>
    </div>
  </AccountFrame>;
}
