import { FormEvent, useState } from 'react';
import { Icon } from './icons';
import { AccountFrame, Messages } from './AccountScreens';
import { t } from '../i18n';

export type SignInAction = 'login' | 'apply' | 'forgot' | 'activate';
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

  if (mode === 'activate') {
    return <AccountFrame title={t('Sign up with an activation code')} below={<button className="link-button signin-switch" onClick={() => switchTo('login')}>
      {t('Back to log in')}<Icon name="chevron" size={18} /></button>}>
      <p className="muted">{t('Your clinic prints an activation code on your visit summary. Enter it with your date of birth, then choose your email and password.')}</p>
      <Messages error={error} notice={notice} />
      <form className="form" onSubmit={(event) => {
        const form = new FormData(event.currentTarget);
        if (String(form.get('password')) !== String(form.get('confirm'))) {
          event.preventDefault();
          (event.currentTarget.elements.namedItem('confirm') as HTMLInputElement).setCustomValidity(t('The two passwords do not match.'));
          event.currentTarget.reportValidity();
          return;
        }
        onSubmit(event, 'activate');
      }}>
        <label htmlFor="activate-code">{t('Activation code')}</label>
        <input id="activate-code" name="code" required maxLength={20} autoComplete="one-time-code" placeholder="ABCD-EFGH-JKLM"
          spellCheck={false} autoCapitalize="characters" disabled={busy} />
        <label htmlFor="activate-dob">{t('Date of birth')}</label>
        <input id="activate-dob" name="dateOfBirth" type="date" required disabled={busy} />
        <label htmlFor="activate-email">{t('Email')}</label>
        <input id="activate-email" name="email" type="email" autoComplete="email" maxLength={254} required disabled={busy} />
        <label htmlFor="activate-password">{t('Create a password')}</label>
        <input id="activate-password" name="password" type="password" autoComplete="new-password" minLength={12} maxLength={72} required disabled={busy} />
        <label htmlFor="activate-confirm">{t('Confirm password')}</label>
        <input id="activate-confirm" name="confirm" type="password" autoComplete="new-password" minLength={12} maxLength={72} required disabled={busy}
          onInput={(event) => event.currentTarget.setCustomValidity('')} />
        <p className="hint">{t('At least 12 characters. A short sentence is easy to remember and hard to guess.')}</p>
        <button className="button primary signin-submit" type="submit" disabled={busy}>{busy ? t('Setting up…') : t('Sign up')}</button>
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
      <p><strong>{t('New to MyChart Ethiopia?')}</strong> {t('Your clinic sends you a sign-up link by email, or gives you an activation code after your visit.')}</p>
      <button className="link-button" type="button" onClick={() => switchTo('activate')}>{t('Sign up with an activation code')}</button>
    </div>
  </AccountFrame>;
}
