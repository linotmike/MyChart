import { FormEvent, useEffect, useState } from 'react';
import { TestLabCredentials, TestLabSummary, testLabApi } from '../api';
import { Loading, PageTitle, errorText } from './PatientPortal';

const CONFIRMATION = 'RETIRE AND RECREATE';
const guidance: Record<string, string> = {
  Doctor: 'Register patients; add and correct conditions, allergies and medications; review results; manage visits and bills.',
  'Clinic staff': 'View the assigned chart and schedule, flag follow-up work, and test institutional billing.',
  Patient: 'View the chart and released results; book visits, message the doctor, request refills and pay sandbox bills.',
  'Front desk': 'Register and link patients, manage the facility schedule and record counter payments. No clinical chart access.',
};

export function TestLab() {
  const [clinic, setClinic] = useState<TestLabSummary | null>(null);
  const [credentials, setCredentials] = useState<TestLabCredentials | null>(null);
  const [confirmation, setConfirmation] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [version, setVersion] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    setClinic(null); setCredentials(null); setConfirmation(''); setError('');
    testLabApi.status(controller.signal).then((result) => {
      if (!controller.signal.aborted) setClinic(result);
    }).catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [version]);

  async function reveal() {
    if (!clinic) return;
    setBusy(true); setError(''); setCredentials(null);
    try { setCredentials(await testLabApi.credentials(clinic.generation)); }
    catch (failure) { setError(errorText(failure)); }
    finally { setBusy(false); }
  }

  async function reset(event: FormEvent) {
    event.preventDefault();
    if (!clinic) return;
    setBusy(true); setError(''); setCredentials(null);
    try { setClinic(await testLabApi.reset(clinic.generation, confirmation)); setConfirmation(''); }
    catch (failure) { setError(errorText(failure)); }
    finally { setBusy(false); }
  }

  return <div>
    <PageTitle title="Test Lab" icon="clipboard" back={false} />
    <p className="muted">Private staging only. Use fictional information, never real patient data.</p>
    {error && <div className="banner error" role="alert">{error}</div>}
    <button className="button" disabled={busy} onClick={() => setVersion((value) => value + 1)}>Refresh Test Lab</button>
    {!clinic ? (!error && <Loading />) : <>
      <section className="card">
        <h2>{clinic.generation ? `Synthetic clinic ${clinic.generation}` : 'No sample clinic yet'}</h2>
        <p>Starter data includes a sample patient, two conditions, an allergy, two medications, three lab results,
          a past encounter, an upcoming appointment, messages, a refill request and two unpaid bills.</p>
        <p>Add more data through the normal clinic and front-desk screens. Cancel visits, void bills or mark records
          entered in error instead of deleting history. Reset below when you want a fresh starting point.</p>
        {clinic.accounts.map((account) => <div key={account.email}>
          <h3>{account.label}</h3><p>{guidance[account.label]}</p>
          <label className="form">{account.label} email
            <input readOnly value={account.email} onFocus={(event) => event.currentTarget.select()} />
          </label>
        </div>)}
        {clinic.generation > 0 && <>
          <p>Reveal the generated password, then use a separate private browser window or log out and sign in as the
            chosen test account. The browser gate still uses your own founder credentials. Doctor and staff logins
            require authenticator enrollment; resets do not enroll or bypass MFA.</p>
          {credentials ? <div>
            <label className="form">Generated test password
              <input readOnly value={credentials.password} autoComplete="off"
                onFocus={(event) => event.currentTarget.select()} />
            </label>
            <p className="muted">This is the initial password for this generation's four synthetic accounts. If you changed
              a password, use that instead or create a fresh clinic. Do not reuse it elsewhere.</p>
            <button className="button" disabled={busy} onClick={() => setCredentials(null)}>Hide test password</button>
          </div> : <button className="button" disabled={busy} onClick={() => void reveal()}>Reveal test password</button>}
        </>}
      </section>
      <section className="card">
        <h2>{clinic.generation ? 'Retire and recreate' : 'Create starter data'}</h2>
        <p>Only this Test Lab's four current test accounts are disabled and signed out; its facility and organization
          are suspended. A fresh clinic and logins replace them. Clinical, financial and audit history stays intact.
          Founder accounts and anything created outside this fixture are not removed.</p>
        <form className="form" onSubmit={(event) => void reset(event)}>
          <label htmlFor="test-lab-confirm">Type {CONFIRMATION} to confirm</label>
          <input id="test-lab-confirm" value={confirmation} autoComplete="off"
            onChange={(event) => setConfirmation(event.target.value)} disabled={busy} />
          <div className="actions"><button className="button primary" disabled={busy || confirmation !== CONFIRMATION}>
            {busy ? 'Working...' : clinic.generation ? 'Retire and create fresh clinic' : 'Create sample clinic'}
          </button></div>
        </form>
      </section>
    </>}
  </div>;
}
