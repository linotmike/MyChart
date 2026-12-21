import { FormEvent, useEffect, useRef, useState } from 'react';
import QRCode from 'qrcode';
import { TwoStepSetup, TwoStepStatus, twoStepApi } from '../api';
import { t } from '../i18n';
import { AccountFrame, Messages } from './AccountScreens';
import { Icon } from './icons';

const errorText = (failure: unknown) => failure instanceof Error ? failure.message : t('Something went wrong. Please try again.');

/** The second step of signing in: the 6-digit code from the app, or a recovery code. */
export function TwoStepCode({ email, onDone, onSignOut }: { email: string; onDone: () => void; onSignOut: () => void }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [recovery, setRecovery] = useState(false);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const code = String(new FormData(event.currentTarget).get('code')).trim();
    setBusy(true); setError('');
    try { await twoStepApi.verify(code); onDone(); } catch (failure) {
      setError(errorText(failure));
      (event.target as HTMLFormElement).reset();
    } finally { setBusy(false); }
  }
  return <AccountFrame title={t('Enter your sign-in code')} below={<button className="link-button signin-switch" onClick={onSignOut}>
    {t('Sign in as someone else')}<Icon name="chevron" size={18} /></button>}>
    <p className="muted">{recovery
      ? t('Enter one of the recovery codes you saved when you turned on two-step sign-in. Each code works once.')
      : t('Open your authenticator app and enter the 6-digit code for MyChart Ethiopia ({email}).', { email })}</p>
    <Messages error={error} notice="" />
    <form className="form" onSubmit={(event) => void submit(event)}>
      <label htmlFor="two-step-code">{recovery ? t('Recovery code') : t('6-digit code')}</label>
      <input id="two-step-code" key={recovery ? 'recovery' : 'app'} name="code" required autoFocus disabled={busy}
        autoComplete="one-time-code" maxLength={recovery ? 11 : 7}
        inputMode={recovery ? 'text' : 'numeric'} pattern={recovery ? undefined : '[0-9 ]{6,7}'}
        placeholder={recovery ? 'abcde-fghjk' : '123456'} spellCheck={false} autoCapitalize="none" />
      <button className="button primary signin-submit" disabled={busy}>{busy ? t('Checking…') : t('Continue')}</button>
    </form>
    <p><button className="link-button" onClick={() => { setRecovery(!recovery); setError(''); }}>
      {recovery ? t('Use the code from my app') : t("I don't have my phone")}</button></p>
  </AccountFrame>;
}

/** Shown after the password to clinic accounts that must turn on two-step sign-in before anything else. */
export function TwoStepRequired({ onDone, onSignOut }: { onDone: () => void; onSignOut: () => void }) {
  const [codes, setCodes] = useState<string[] | null>(null);
  return <AccountFrame title={t('Set up two-step sign-in')} below={<button className="link-button signin-switch" onClick={onSignOut}>
    {t('Log out')}<Icon name="chevron" size={18} /></button>}>
    {codes ? <RecoveryCodes codes={codes} onDone={onDone} /> : <>
      <p className="muted">{t('Your clinic account can open patient records, so it needs a second step when you sign in: a code from an authenticator app on your phone, such as Google Authenticator or Microsoft Authenticator.')}</p>
      <Enroll onEnabled={setCodes} />
    </>}
  </AccountFrame>;
}

/** The setup steps: scan the QR code (or type the key), then prove it with a code. */
function Enroll({ onEnabled, onCancel }: { onEnabled: (codes: string[]) => void; onCancel?: () => void }) {
  const [setup, setSetup] = useState<TwoStepSetup | null>(null);
  const [qr, setQr] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  // One setup request per screen, even when React runs this effect twice in development.
  const request = useRef<Promise<TwoStepSetup> | null>(null);
  useEffect(() => {
    let live = true;
    request.current ??= twoStepApi.setup();
    request.current.then(async (next) => {
      if (!live) return;
      setSetup(next);
      setQr(await QRCode.toDataURL(next.uri, { margin: 1, width: 200, errorCorrectionLevel: 'M' }));
    }).catch((failure: unknown) => { if (live) setError(errorText(failure)); });
    return () => { live = false; };
  }, []);
  async function confirm(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const code = String(new FormData(event.currentTarget).get('code')).trim();
    setBusy(true); setError('');
    try { onEnabled(await twoStepApi.enable(code)); } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }
  if (!setup) return error ? <p className="field-error" role="alert">{error}</p> : <p className="muted">{t('Loading…')}</p>;
  const grouped = setup.secret.match(/.{1,4}/g)?.join(' ') ?? setup.secret;
  return <div className="two-step-setup">
    <ol className="steps">
      <li>{t('Install an authenticator app on your phone, such as Google Authenticator or Microsoft Authenticator.')}</li>
      <li>{t('In the app, add an account and scan this code.')}
        {qr && <img className="two-step-qr" src={qr} width={200} height={200} alt={t('QR code for your authenticator app')} />}
        <details><summary>{t("Can't scan it? Type this key instead")}</summary>
          <code className="two-step-key" data-testid="two-step-key">{grouped}</code></details></li>
      <li>{t('Enter the 6-digit code the app shows.')}</li>
    </ol>
    <form className="form" onSubmit={(event) => void confirm(event)}>
      <label htmlFor="two-step-enable">{t('6-digit code')}</label>
      <input id="two-step-enable" name="code" required inputMode="numeric" pattern="[0-9 ]{6,7}" maxLength={7}
        autoComplete="one-time-code" placeholder="123456" disabled={busy} />
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions"><button className="button primary" disabled={busy}>{busy ? t('Checking…') : t('Turn on')}</button>
        {onCancel && <button type="button" className="button" onClick={onCancel} disabled={busy}>{t('Cancel')}</button>}</div>
    </form>
  </div>;
}

/** Recovery codes are shown once. The person must say they saved them before moving on. */
function RecoveryCodes({ codes, onDone }: { codes: string[]; onDone: () => void }) {
  const [saved, setSaved] = useState(false);
  const text = codes.join('\n');
  return <div className="two-step-codes">
    <p className="banner ok-banner" role="status">{t('Two-step sign-in is on.')}</p>
    <p>{t('Save these recovery codes somewhere safe, such as on paper at home. If you lose your phone, each code lets you sign in once. They will not be shown again.')}</p>
    <ul className="recovery-codes" aria-label={t('Recovery codes')}>{codes.map((code) => <li key={code}><code>{code}</code></li>)}</ul>
    <div className="actions">
      <button type="button" className="button" onClick={() => void navigator.clipboard?.writeText(text)}>{t('Copy codes')}</button>
      <button type="button" className="button" onClick={() => {
        const link = document.createElement('a');
        link.href = URL.createObjectURL(new Blob([`MyChart Ethiopia recovery codes\n\n${text}\n`], { type: 'text/plain' }));
        link.download = 'mychart-recovery-codes.txt'; link.click(); URL.revokeObjectURL(link.href);
      }}>{t('Download')}</button>
    </div>
    <label className="check"><input type="checkbox" checked={saved} onChange={(event) => setSaved(event.target.checked)} />
      {t('I have saved my recovery codes')}</label>
    <div className="actions"><button className="button primary" disabled={!saved} onClick={onDone}>{t('Continue')}</button></div>
  </div>;
}

/** The settings card: turn two-step sign-in on or off, and get new recovery codes. */
export function TwoStepSettings({ notify }: { notify: (text: string) => void }) {
  const [status, setStatus] = useState<TwoStepStatus | null>(null);
  const [mode, setMode] = useState<'view' | 'enroll' | 'codes' | 'replace' | 'disable'>('view');
  const [codes, setCodes] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [version, setVersion] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    twoStepApi.status(controller.signal).then(setStatus)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [version]);
  const reload = () => { setMode('view'); setError(''); setVersion((v) => v + 1); };
  async function act(event: FormEvent<HTMLFormElement>, work: (value: string) => Promise<void>) {
    event.preventDefault();
    const value = String(new FormData(event.currentTarget).get('value'));
    setBusy(true); setError('');
    try { await work(value); } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }
  if (!status) return error ? <section className="card"><h2>{t('Two-step sign-in')}</h2><p className="field-error" role="alert">{error}</p></section> : null;
  return <section className="card" data-testid="two-step-settings">
    <h2>{t('Two-step sign-in')}</h2>
    {mode === 'enroll' && <Enroll onEnabled={(next) => { setCodes(next); setMode('codes'); }} onCancel={() => setMode('view')} />}
    {mode === 'codes' && <RecoveryCodes codes={codes} onDone={() => { notify(t('Two-step sign-in is on.')); reload(); }} />}
    {mode === 'view' && (status.enabled ? <>
      <p><span className="badge ok">{t('On')}</span> {t('When you sign in, you also enter a code from your authenticator app.')}</p>
      <p className="muted">{t('{count} recovery codes left.', { count: status.recoveryCodesLeft })}</p>
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions">
        <button className="button" onClick={() => setMode('replace')}>{t('Get new recovery codes')}</button>
        {!status.required && <button className="button danger" onClick={() => setMode('disable')}>{t('Turn off')}</button>}
      </div>
      {status.required && <p className="hint">{t('Your clinic role requires two-step sign-in.')}</p>}
    </> : <>
      <p>{t('Protect your record with a second step: after your password, enter a code from an authenticator app on your phone. Someone who learns your password still cannot sign in.')}</p>
      <div className="actions"><button className="button primary" onClick={() => setMode('enroll')}>{t('Turn on two-step sign-in')}</button></div>
    </>)}
    {mode === 'replace' && <form className="form" onSubmit={(event) => void act(event, async (code) => {
      setCodes(await twoStepApi.newRecoveryCodes(code.trim())); setMode('codes');
    })}>
      <p>{t('Your old recovery codes will stop working. Enter a code from your app to continue.')}</p>
      <label htmlFor="two-step-replace">{t('6-digit code')}</label>
      <input id="two-step-replace" name="value" required inputMode="numeric" maxLength={7} autoComplete="one-time-code" disabled={busy} />
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions"><button className="button primary" disabled={busy}>{t('Get new codes')}</button>
        <button type="button" className="button" onClick={() => { setMode('view'); setError(''); }}>{t('Cancel')}</button></div>
    </form>}
    {mode === 'disable' && <form className="form" onSubmit={(event) => void act(event, async (password) => {
      await twoStepApi.disable(password); notify(t('Two-step sign-in is off.')); reload();
    })}>
      <p>{t('Enter your password to turn off two-step sign-in.')}</p>
      <label htmlFor="two-step-password">{t('Password')}</label>
      <input id="two-step-password" name="value" type="password" required autoComplete="current-password" disabled={busy} />
      {error && <p className="field-error" role="alert">{error}</p>}
      <div className="actions"><button className="button danger" disabled={busy}>{t('Turn off')}</button>
        <button type="button" className="button" onClick={() => { setMode('view'); setError(''); }}>{t('Cancel')}</button></div>
    </form>}
  </section>;
}
