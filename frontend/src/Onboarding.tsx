import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { careApi, onboardingApi, patientInvitationApi, staffInvitationApi, UNAUTHORIZED_EVENT, type Session, TWO_STEP_PENDING, TWO_STEP_SETUP } from './api';
import { TwoStepCode, TwoStepRequired } from './portal/TwoStep';
import { AcceptInvitation, ResetPassword } from './portal/AccountScreens';
import { ClinicPortal } from './portal/ClinicPortal';
import { Loading } from './portal/PatientPortal';
import { PatientPortal } from './portal/PatientPortal';
import { SignIn, type SignInAction } from './portal/SignIn';
import { t } from './i18n';

const TOKEN = /^[A-Za-z0-9_-]{43}$/;

/** Reads #invite=… or #reset=… without side effects (React may call state initializers twice). */
function hashToken(name: 'invite' | 'reset' | 'proxy' | 'staff' | 'join'): string | null {
  return new URLSearchParams(window.location.hash.slice(1)).get(name);
}

/** Removes a token from the address bar so it is not kept in history or shown over someone's shoulder. */
function clearHash() {
  if (hashToken('invite') !== null || hashToken('reset') !== null || hashToken('proxy') !== null || hashToken('staff') !== null
    || hashToken('join') !== null) {
    window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search);
  }
}

function message(error: unknown): string {
  return error instanceof Error ? error.message : 'Something went wrong. Please try again.';
}

/** The app shell: works out who is signed in and shows the right screen. */
export function Onboarding() {
  const [invite, setInvite] = useState<string | null>(() => hashToken('invite'));
  const [reset, setReset] = useState<string | null>(() => hashToken('invite') === null ? hashToken('reset') : null);
  const [proxy, setProxy] = useState<string | null>(() => hashToken('proxy'));
  const [staff, setStaff] = useState<string | null>(() => hashToken('staff'));
  const [join, setJoin] = useState<string | null>(() => hashToken('join'));
  const [joinAt, setJoinAt] = useState<{ hospital: string; firstName: string; channel: 'EMAIL' | 'SMS'; emailFixed: boolean } | null>(null);
  const [session, setSession] = useState<Session | null>(null);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  const clearMessages = () => { setError(''); setNotice(''); };

  useEffect(() => {
    clearHash();
    const receive = () => {
      const nextInvite = hashToken('invite');
      const nextReset = nextInvite === null ? hashToken('reset') : null;
      const nextProxy = hashToken('proxy');
      const nextStaff = hashToken('staff');
      const nextJoin = hashToken('join');
      if (nextInvite === null && nextReset === null && nextProxy === null && nextStaff === null && nextJoin === null) return;
      clearHash();
      if (nextInvite !== null) setInvite(nextInvite);
      if (nextReset !== null) setReset(nextReset);
      if (nextProxy !== null) setProxy(nextProxy);
      if (nextStaff !== null) setStaff(nextStaff);
      if (nextJoin !== null) setJoin(nextJoin);
      clearMessages();
    };
    window.addEventListener('hashchange', receive);
    return () => window.removeEventListener('hashchange', receive);
  }, []);

  useEffect(() => {
    const expired = () => setSession((current) => {
      if (current) { setError(''); setNotice(t('Your session ended. Please log in again.')); }
      return null;
    });
    window.addEventListener(UNAUTHORIZED_EVENT, expired);
    return () => window.removeEventListener(UNAUTHORIZED_EVENT, expired);
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    onboardingApi.session(controller.signal).then(setSession).catch((failure: unknown) => {
      if (!controller.signal.aborted) setError(message(failure));
    }).finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, []);

  const signIn = useCallback(async (email: string, password: string) => {
    await onboardingApi.login(email, password);
    const current = await onboardingApi.session(new AbortController().signal);
    if (!current) throw new Error('We could not confirm your sign-in. Please try again.');
    clearHash();
    setSession(current);
  }, []);

  async function submit(event: FormEvent<HTMLFormElement>, action: SignInAction) {
    event.preventDefault();
    const form = event.currentTarget;
    const fields = new FormData(form);
    const email = String(fields.get('email')).trim();
    setBusy(true); clearMessages();
    try {
      if (action === 'login') {
        await signIn(email, String(fields.get('password')));
      } else if (action === 'activate') {
        const password = String(fields.get('password'));
        await onboardingApi.activate(String(fields.get('code')).trim(), String(fields.get('dateOfBirth')), email, password);
        await signIn(email, password);
      } else if (action === 'apply') {
        await onboardingApi.apply(email, String(fields.get('password')), String(fields.get('displayName')).trim());
        setNotice(t('Application submitted. You can log in once an administrator approves it.'));
        form.reset();
      } else {
        await onboardingApi.requestPasswordReset(email);
        setNotice(t('If an account uses that email, we sent a reset link. It expires in 30 minutes.'));
        form.reset();
      }
    } catch (failure) {
      setError(message(failure));
      if (action === 'login') (form.elements.namedItem('password') as HTMLInputElement | null)?.select();
    } finally {
      setBusy(false);
    }
  }

  async function logout() {
    setBusy(true); clearMessages();
    try {
      await onboardingApi.logout();
    } catch {
      // The session may already be gone; signing out locally is still right.
    } finally {
      window.location.hash = '';
      setSession(null); setNotice(t('You have logged out.')); setBusy(false);
    }
  }

  // Sign out without leaving the invitation screen, so the link can still be accepted.
  async function signOutForInvitation() {
    setBusy(true); clearMessages();
    try { await onboardingApi.logout(); } catch { /* the session may already be gone */ }
    finally { setSession(null); setBusy(false); }
  }

  async function accept(email: string, password: string) {
    setBusy(true); clearMessages();
    try {
      if (!invite || !TOKEN.test(invite)) throw new Error('This invitation link is incomplete. Ask your clinic to send a new one.');
      await careApi.accept(invite, email, password);
      setInvite(null);
      await signIn(email, password);
    } catch (failure) {
      setError(message(failure));
    } finally { setBusy(false); }
  }

  async function acceptFamilyAccess(email: string, password: string) {
    setBusy(true); clearMessages();
    try {
      if (!proxy || !TOKEN.test(proxy)) throw new Error('This invitation link is incomplete. Ask for a new one.');
      await careApi.acceptProxy(proxy, email, password);
      setProxy(null);
      await signIn(email, password);
    } catch (failure) {
      setError(message(failure));
    } finally { setBusy(false); }
  }

  async function joinStaff(email: string, password: string) {
    setBusy(true); clearMessages();
    try {
      if (!staff || !TOKEN.test(staff)) throw new Error('This invitation link is incomplete. Ask for a new one.');
      await staffInvitationApi.accept(staff, email, password);
      setStaff(null);
      await signIn(email, password);
    } catch (failure) {
      setError(message(failure));
    } finally { setBusy(false); }
  }

  useEffect(() => {
    if (join === null) { setJoinAt(null); return; }
    if (!TOKEN.test(join)) { setError(t('This invitation link is incomplete. Ask the hospital for a new one.')); return; }
    patientInvitationApi.preview(join).then(setJoinAt).catch((failure: unknown) => setError(message(failure)));
  }, [join]);

  async function joinAsPatient(email: string, password: string, dateOfBirth?: string) {
    setBusy(true); clearMessages();
    try {
      if (!join || !TOKEN.test(join)) throw new Error('This invitation link is incomplete. Ask the hospital for a new one.');
      if (!dateOfBirth) throw new Error('Enter your date of birth.');
      await patientInvitationApi.accept(join, email, password, dateOfBirth);
      setJoin(null);
      await signIn(email, password);
    } catch (failure) {
      setError(message(failure));
    } finally { setBusy(false); }
  }

  async function choosePassword(password: string) {
    setBusy(true); clearMessages();
    try {
      if (!reset || !TOKEN.test(reset)) throw new Error('This reset link is incomplete. Request a new one.');
      await onboardingApi.confirmPasswordReset(reset, password);
      setReset(null); setSession(null);
      setNotice(t('Your password was changed. Log in with your new password.'));
    } catch (failure) {
      setError(message(failure));
    } finally { setBusy(false); }
  }

  if (loading) return <div className="portal signin-page"><Loading /></div>;
  if (invite !== null) {
    return <AcceptInvitation busy={busy} error={error} onAccept={(email, password) => void accept(email, password)}
      onCancel={() => { setInvite(null); clearMessages(); }}
      signedInAs={session?.email} onSignOut={() => void signOutForInvitation()} />;
  }
  if (proxy !== null) {
    return <AcceptInvitation busy={busy} error={error} onAccept={(email, password) => void acceptFamilyAccess(email, password)}
      onCancel={() => { setProxy(null); clearMessages(); }} title={t('Accept family access')}
      signedInAs={session?.email} onSignOut={() => void signOutForInvitation()}
      intro={t('You\'ve been invited to help manage a family member\'s health record. Enter the email address the invitation was sent to and choose a password. If you already have a MyChart account, enter its password.')} />;
  }
  if (staff !== null) {
    return <AcceptInvitation busy={busy} error={error} onAccept={(email, password) => void joinStaff(email, password)}
      onCancel={() => { setStaff(null); clearMessages(); }} title={t('Join your team on MyChart')}
      signedInAs={session?.email} onSignOut={() => void signOutForInvitation()}
      intro={t('You\'ve been invited to work in MyChart for a hospital, clinic or pharmacy. Enter the email address the invitation was sent to and choose a password of at least 12 characters. If you already have a MyChart staff account, enter its password.')} />;
  }
  if (join !== null) {
    return <AcceptInvitation busy={busy} error={error} askBirthDate
      onAccept={(email, password, dob) => void joinAsPatient(email, password, dob)}
      onCancel={() => { setJoin(null); clearMessages(); }} title={joinAt ? t('Welcome, {0}', { 0: String(joinAt.firstName) }) : t('Open your MyChart account')}
      signedInAs={session?.email} onSignOut={() => void signOutForInvitation()}
      intro={joinAt ? `${joinAt.hospital} invites you to MyChart Ethiopia, to see your visits, test results and bills. `
        + (joinAt.emailFixed ? 'Enter the email address the invitation was sent to, ' : 'Choose the email address you want to sign in with, ')
        + 'your date of birth, and a password of at least 12 characters.'
        : t('Your hospital invited you to MyChart Ethiopia. Enter your email address, your date of birth and a password.')} />;
  }
  if (reset !== null) {
    return <ResetPassword busy={busy} error={error} onReset={(password) => void choosePassword(password)}
      onCancel={() => { setReset(null); clearMessages(); }} />;
  }
  const refreshSession = () => {
    onboardingApi.session(new AbortController().signal).then(setSession).catch((failure: unknown) => setError(message(failure)));
  };
  if (session?.roles.includes(TWO_STEP_PENDING)) {
    return <TwoStepCode email={session.email} onDone={refreshSession} onSignOut={() => void logout()} />;
  }
  if (session?.roles.includes(TWO_STEP_SETUP)) return <TwoStepRequired onDone={refreshSession} onSignOut={() => void logout()} />;
  if (session?.roles.includes('ROLE_PATIENT')) return <PatientPortal session={session} onSignOut={() => void logout()} />;
  if (session) return <ClinicPortal key={session.email} session={session} onSignOut={() => void logout()} />;
  return <SignIn busy={busy} error={error} notice={notice} onSubmit={(event, action) => void submit(event, action)} />;
}
