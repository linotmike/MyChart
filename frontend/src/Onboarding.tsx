import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { careApi, onboardingApi, UNAUTHORIZED_EVENT, type Session } from './api';
import { AcceptInvitation, ResetPassword } from './portal/AccountScreens';
import { ClinicPortal } from './portal/ClinicPortal';
import { Loading } from './portal/PatientPortal';
import { PatientPortal } from './portal/PatientPortal';
import { SignIn, type SignInAction } from './portal/SignIn';

const TOKEN = /^[A-Za-z0-9_-]{43}$/;

/** Reads #invite=… or #reset=… once and removes it from the address bar, so the token is not kept in history. */
function takeHashToken(name: 'invite' | 'reset'): string | null {
  const token = new URLSearchParams(window.location.hash.slice(1)).get(name);
  if (token !== null) window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search);
  return token;
}

function message(error: unknown): string {
  return error instanceof Error ? error.message : 'Something went wrong. Please try again.';
}

/** The app shell: works out who is signed in and shows the right screen. */
export function Onboarding() {
  const [invite, setInvite] = useState<string | null>(() => takeHashToken('invite'));
  const [reset, setReset] = useState<string | null>(() => takeHashToken('reset'));
  const [session, setSession] = useState<Session | null>(null);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  const clearMessages = () => { setError(''); setNotice(''); };

  useEffect(() => {
    const receive = () => {
      const nextInvite = takeHashToken('invite');
      const nextReset = nextInvite === null ? takeHashToken('reset') : null;
      if (nextInvite !== null) { setInvite(nextInvite); clearMessages(); }
      if (nextReset !== null) { setReset(nextReset); clearMessages(); }
    };
    window.addEventListener('hashchange', receive);
    return () => window.removeEventListener('hashchange', receive);
  }, []);

  useEffect(() => {
    const expired = () => setSession((current) => {
      if (current) { setError(''); setNotice('Your session ended. Please log in again.'); }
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
    if (window.location.hash) window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search);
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
      } else if (action === 'apply') {
        await onboardingApi.apply(email, String(fields.get('password')), String(fields.get('displayName')).trim());
        setNotice('Application submitted. You can log in once an administrator approves it.');
        form.reset();
      } else {
        await onboardingApi.requestPasswordReset(email);
        setNotice('If an account uses that email, we sent a reset link. It expires in 30 minutes.');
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
      setSession(null); setNotice('You have logged out.'); setBusy(false);
    }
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

  async function choosePassword(password: string) {
    setBusy(true); clearMessages();
    try {
      if (!reset || !TOKEN.test(reset)) throw new Error('This reset link is incomplete. Request a new one.');
      await onboardingApi.confirmPasswordReset(reset, password);
      setReset(null); setSession(null);
      setNotice('Your password was changed. Log in with your new password.');
    } catch (failure) {
      setError(message(failure));
    } finally { setBusy(false); }
  }

  if (loading) return <div className="portal signin-page"><Loading /></div>;
  if (invite !== null) {
    return <AcceptInvitation busy={busy} error={error} onAccept={(email, password) => void accept(email, password)}
      onCancel={() => { setInvite(null); clearMessages(); }} />;
  }
  if (reset !== null) {
    return <ResetPassword busy={busy} error={error} onReset={(password) => void choosePassword(password)}
      onCancel={() => { setReset(null); clearMessages(); }} />;
  }
  if (session?.roles.includes('ROLE_PATIENT')) return <PatientPortal session={session} onSignOut={() => void logout()} />;
  if (session) return <ClinicPortal key={session.email} session={session} onSignOut={() => void logout()} />;
  return <SignIn busy={busy} error={error} notice={notice} onSubmit={(event, action) => void submit(event, action)} />;
}
