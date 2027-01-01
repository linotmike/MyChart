import { FormEvent, ReactNode, useState } from 'react';
import { Icon, Logo } from './icons';
import './portal.css';
import { t } from '../i18n';
import { LanguageSwitch } from '../i18n/LanguageSwitch';

/** Shared frame for the signed-out screens: brand band, one centered card, privacy note. */
export function AccountFrame({ title, children, below }: { title: string; children: ReactNode; below?: ReactNode }) {
  return <div className="portal signin-page">
    <div className="signin-hero">
      <LanguageSwitch className="on-dark corner" />
      <div className="signin-brand"><Logo size={56} /><span>{t('MyChart')}{' '}<b>{t('Ethiopia')}</b></span></div>
      <p>{t('Your health record, appointments, results and bills, in one place, at every participating clinic.')}</p>
    </div>
    <main className="signin-main">
      <section className="card signin-card" aria-labelledby="account-title">
        <h1 id="account-title">{title}</h1>
        {children}
      </section>
      {below}
      <p className="signin-foot"><Icon name="shield" size={18} />{t('Your information is protected under Ethiopia\'s Personal Data Protection Proclamation.')}</p>
    </main>
  </div>;
}

export function Messages({ error, notice }: { error: string; notice: string }) {
  return <>
    {notice && <p className="banner ok-banner" role="status">{notice}</p>}
    {error && <p className="banner error" role="alert">{error}</p>}
  </>;
}

const passwordProblem = (password: string, confirm: string) => {
  if (password.length < 12) return 'Use at least 12 characters.';
  if (new TextEncoder().encode(password).length > 72) return 'That password is too long.';
  if (password !== confirm) return 'The two passwords do not match.';
  return '';
};

export function AcceptInvitation({ busy, error, onAccept, onCancel, title = 'Set up your account', intro, signedInAs, onSignOut, askBirthDate }: {
  busy: boolean; error: string; onAccept: (email: string, password: string, dateOfBirth?: string) => void; onCancel: () => void;
  title?: string; intro?: string;
  /** Invitations from a hospital also ask for the date of birth, so a forwarded link alone is not enough. */
  askBirthDate?: boolean;
  /** Someone is already signed in on this browser. An invitation can't be accepted into another person's session. */
  signedInAs?: string; onSignOut?: () => void;
}) {
  const [problem, setProblem] = useState('');
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const password = String(form.get('password'));
    const issue = passwordProblem(password, String(form.get('confirm')));
    setProblem(issue);
    if (!issue) onAccept(String(form.get('email')).trim(), password, askBirthDate ? String(form.get('dob')) : undefined);
  }
  return <AccountFrame title={title} below={<button className="link-button signin-switch" onClick={onCancel}>
    {t('I already have an account')}<Icon name="chevron" size={18} /></button>}>
    <p className="muted">{intro ?? t('Your clinic invited you to MyChart Ethiopia. Enter the email address the invitation was sent to and choose a password. If you already have an account, enter its current password.')}</p>
    <Messages error={problem || error} notice="" />
    {signedInAs ? <div className="form" data-testid="invite-signed-in">
      <p>{t("You're signed in as {email}. Sign out to accept this invitation.", { email: signedInAs })}</p>
      <p className="hint">{t('If this invitation is for someone else, ask them to open the link on their own device.')}</p>
      <button className="button primary signin-submit" disabled={busy} onClick={onSignOut}>{t('Sign out')}</button>
    </div> : <form className="form" onSubmit={submit}>
      <label htmlFor="invite-email">{t('Email')}</label>
      <input id="invite-email" name="email" type="email" autoComplete="email" maxLength={254} required disabled={busy} />
      {askBirthDate && <><label htmlFor="invite-dob">{t('Date of birth')}</label>
        <input id="invite-dob" name="dob" type="date" required disabled={busy} /></>}
      <label htmlFor="invite-password">{t('Password')}</label>
      <input id="invite-password" name="password" type="password" autoComplete="new-password" minLength={12} maxLength={72} required disabled={busy} />
      <label htmlFor="invite-confirm">{t('Confirm password')}</label>
      <input id="invite-confirm" name="confirm" type="password" autoComplete="new-password" minLength={12} maxLength={72} required disabled={busy} />
      <p className="hint">{t('At least 12 characters. A short sentence is easy to remember and hard to guess.')}</p>
      <button className="button primary signin-submit" disabled={busy}>{busy ? t('Setting up…') : t('Accept invitation')}</button>
    </form>}
  </AccountFrame>;
}

export function ResetPassword({ busy, error, onReset, onCancel }: {
  busy: boolean; error: string; onReset: (password: string) => void; onCancel: () => void;
}) {
  const [problem, setProblem] = useState('');
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const password = String(form.get('password'));
    const issue = passwordProblem(password, String(form.get('confirm')));
    setProblem(issue);
    if (!issue) onReset(password);
  }
  return <AccountFrame title={t('Choose a new password')} below={<button className="link-button signin-switch" onClick={onCancel}>
    {t('Back to log in')}<Icon name="chevron" size={18} /></button>}>
    <Messages error={problem || error} notice="" />
    <form className="form" onSubmit={submit}>
      <label htmlFor="reset-password">{t('New password')}</label>
      <input id="reset-password" name="password" type="password" autoComplete="new-password" minLength={12} maxLength={72} required disabled={busy} />
      <label htmlFor="reset-confirm">{t('Confirm new password')}</label>
      <input id="reset-confirm" name="confirm" type="password" autoComplete="new-password" minLength={12} maxLength={72} required disabled={busy} />
      <p className="hint">{t('At least 12 characters. This link works once and expires 30 minutes after it was sent.')}</p>
      <button className="button primary signin-submit" disabled={busy}>{busy ? t('Saving…') : t('Save new password')}</button>
    </form>
  </AccountFrame>;
}
