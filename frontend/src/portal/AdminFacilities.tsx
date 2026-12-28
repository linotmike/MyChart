import { FormEvent, useEffect, useState } from 'react';
import { AdminProvider, Connection, Facility, FacilityCapabilities, WorkflowAuthority, FacilityType, IntegrationKey, OrganizationSummary, SynchronizationOverview, adminApi, organizationApi } from '../api';
import { ConfirmButton, EmptyCard, Loading, PageTitle, errorText, shortDate } from './PatientPortal';
import { Icon } from './icons';

const TYPES: { id: FacilityType; label: string }[] = [
  { id: 'HOSPITAL', label: 'Hospital' }, { id: 'CLINIC', label: 'Clinic' }, { id: 'HEALTH_CENTER', label: 'Health center' },
  { id: 'LABORATORY', label: 'Laboratory' }, { id: 'PHARMACY', label: 'Pharmacy' }, { id: 'DIAGNOSTIC_IMAGING', label: 'Diagnostic imaging' },
];
const typeLabel = (type: FacilityType) => TYPES.find((t) => t.id === type)?.label ?? type;

/** Administrators register facilities, say how each keeps its records, and connect an EMR with a key. */
export function AdminFacilities({ notify }: { notify: (text: string) => void }) {
  const [facilities, setFacilities] = useState<Facility[] | null>(null);
  const [openId, setOpenId] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [version, setVersion] = useState(0);
  const [organizations, setOrganizations] = useState<OrganizationSummary[]>([]);
  useEffect(() => {
    const controller = new AbortController();
    adminApi.facilities(controller.signal).then((page) => setFacilities(page.content))
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    organizationApi.list(controller.signal).then(setOrganizations).catch(() => setOrganizations([]));
    return () => controller.abort();
  }, [version]);

  async function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const f = new FormData(event.currentTarget);
    const value = (name: string) => String(f.get(name) ?? '').trim();
    setBusy(true); setError('');
    try {
      const created = await adminApi.createFacility({
        name: value('name'), type: value('type') as FacilityType, ownership: value('ownership') as Facility['ownership'],
        region: value('region'), city: value('city'), phone: value('phone'), licenseNumber: value('license'),
        organizationId: value('organization') || null, registerId: value('register'),
      });
      notify(`${created.name} added.`); setAdding(false); setOpenId(created.id); setVersion((v) => v + 1);
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }

  const open = facilities?.find((f) => f.id === openId);
  if (open) return <FacilityDetail facility={open} notify={notify} back={() => { setOpenId(null); setVersion((v) => v + 1); }} />;

  return <div>
    <PageTitle back={false} title="Facilities" icon="home">
      <button className="button primary" onClick={() => setAdding(!adding)}><Icon name="plus" size={18} />Add a facility</button>
    </PageTitle>
    <p className="muted">Hospitals, clinics, labs and pharmacies on MyChart Ethiopia. Configure workflow authority and connect the external systems each facility uses.</p>
    {error && <div className="banner error" role="alert">{error}</div>}
    {adding && <section className="card"><h2>Add a facility</h2>
      <form className="form" onSubmit={(event) => void create(event)}>
        <label htmlFor="fa-name">Name</label><input id="fa-name" name="name" required maxLength={160} disabled={busy} placeholder="e.g. St. Paul's Hospital" />
        <div className="two-col"><div><label htmlFor="fa-type">Type</label>
          <select id="fa-type" name="type" disabled={busy}>{TYPES.map((t) => <option key={t.id} value={t.id}>{t.label}</option>)}</select></div>
          <div><label htmlFor="fa-own">Ownership</label><select id="fa-own" name="ownership" disabled={busy}>
            <option value="PUBLIC">Public</option><option value="PRIVATE">Private</option><option value="NGO">NGO</option></select></div></div>
        <div className="two-col"><div><label htmlFor="fa-region">Region</label><input id="fa-region" name="region" required maxLength={60} defaultValue="Addis Ababa" disabled={busy} /></div>
          <div><label htmlFor="fa-city">City</label><input id="fa-city" name="city" required maxLength={80} defaultValue="Addis Ababa" disabled={busy} /></div></div>
        <div className="two-col"><div><label htmlFor="fa-phone">Phone <span className="muted inline">optional</span></label><input id="fa-phone" name="phone" type="tel" maxLength={30} disabled={busy} /></div>
          <div><label htmlFor="fa-license">License number <span className="muted inline">optional</span></label><input id="fa-license" name="license" maxLength={60} disabled={busy} /></div></div>
        <label htmlFor="fa-register">Master Facility Register ID <span className="muted inline">optional, exactly as the register shows it</span></label>
        <input id="fa-register" name="register" maxLength={60} pattern="[A-Za-z0-9_\-]*" disabled={busy} />
        <label htmlFor="fa-org">Organization</label>
        <select id="fa-org" name="organization" disabled={busy} defaultValue="">
          <option value="">A new organization with this name</option>
          {organizations.filter((o) => o.status === 'ACTIVE').map((o) => <option key={o.id} value={o.id}>{o.name}</option>)}</select>
        <div className="actions"><button className="button primary" disabled={busy}>Add facility</button>
          <button type="button" className="button" onClick={() => setAdding(false)}>Cancel</button></div>
      </form></section>}
    {facilities === null ? (!error && <Loading />) : facilities.length === 0 && !adding
      ? <EmptyCard icon="home" title="No facilities yet" text="Add the first hospital or clinic." />
      : <ul className="rows card">{facilities.map((f) => <li key={f.id}>
        <span><strong>{f.name}</strong><span className="muted">{typeLabel(f.type)} · {f.city}</span></span>
        <span className="row-end">
          {f.status === 'SUSPENDED' && <span className="badge danger">Suspended</span>}
          <span className={`badge ${f.recordSystem === 'EXTERNAL' ? 'warn' : 'ok'}`}>{f.recordSystem === 'EXTERNAL' ? `Own EMR${f.externalSystemName ? `: ${f.externalSystemName}` : ''}` : 'Charts in MyChart'}</span>
          <button className="button small" onClick={() => setOpenId(f.id)}>Manage</button>
        </span></li>)}</ul>}
  </div>;
}

function FacilityDetail({ facility, notify, back }: { facility: Facility; notify: (text: string) => void; back: () => void }) {
  const [connection, setConnection] = useState<Connection | null>(null);
  const [recordSystem, setRecordSystem] = useState<Connection['recordSystem'] | null>(null);
  const [licence, setLicence] = useState(facility.licenseNumber ?? '');
  const [organizationName, setOrganizationName] = useState<string | null>(null);
  useEffect(() => {
    if (facility.type !== 'PHARMACY' || !facility.organizationId) return;
    const controller = new AbortController();
    organizationApi.detail(facility.organizationId, controller.signal).then((o) => setOrganizationName(o.name)).catch(() => undefined);
    return () => controller.abort();
  }, [facility.type, facility.organizationId]);
  const [keys, setKeys] = useState<IntegrationKey[]>([]);
  const [doctors, setDoctors] = useState<{ id: string; displayName: string }[]>([]);
  const [directory, setDirectory] = useState<AdminProvider[]>([]);
  const [issued, setIssued] = useState<string | null>(null);
  const [synchronization, setSynchronization] = useState<SynchronizationOverview | null>(null);
  const [synchronizationError, setSynchronizationError] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [version, setVersion] = useState(0);
  useEffect(() => {
    const controller = new AbortController(); const s = controller.signal;
    Promise.all([adminApi.connection(facility.id, s), adminApi.keys(facility.id, s), adminApi.facility(facility.id, s), adminApi.providers(s)])
      .then(([c, k, detail, all]) => { setConnection(c); setKeys(k); setDoctors(detail.providers); setDirectory(all); })
      .catch((failure: unknown) => { if (!s.aborted) setError(errorText(failure)); });
    setSynchronizationError('');
    adminApi.synchronization(facility.id, s).then(setSynchronization)
      .catch((failure: unknown) => { if (!s.aborted) setSynchronizationError(errorText(failure)); });
    return () => controller.abort();
  }, [facility.id, version]);
  const act = async (work: () => Promise<unknown>, done?: string) => {
    setBusy(true); setError('');
    try { await work(); if (done) notify(done); setVersion((v) => v + 1); } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  };
  if (!connection) return error ? <div className="banner error" role="alert">{error}</div> : <Loading />;
  const isPharmacy = facility.type === 'PHARMACY';
  const system = recordSystem ?? connection.recordSystem;
  const setSystem = (value: Connection['recordSystem']) => setRecordSystem(value);
  const external = connection.capabilities
    ? [connection.capabilities.clinical, connection.capabilities.scheduling, connection.capabilities.refills,
      connection.capabilities.results].includes('EXTERNAL')
    : connection.recordSystem === 'EXTERNAL';
  const endpoint = `${window.location.origin}/fhir/r4`;

  return <div>
    <div className="page-title"><button className="back" onClick={back} aria-label="Back to facilities"><Icon name="back" /></button>
      <span className="page-icon"><Icon name="home" size={26} /></span><h1>{facility.name}</h1></div>
    <p className="muted">{typeLabel(facility.type)} · {facility.city}{facility.phone ? ` · ${facility.phone}` : ''}</p>
    <section className="card"><h2>Ministry of Health register</h2>
      <form className="form" data-testid="register-id" onSubmit={(event) => {
        event.preventDefault();
        const registerId = String(new FormData(event.currentTarget).get('register') ?? '').trim();
        void act(() => adminApi.updateFacility(facility.id, {
          name: facility.name, type: facility.type, ownership: facility.ownership, region: facility.region, city: facility.city,
          subCity: facility.subCity ?? '', addressLine: facility.addressLine ?? '', phone: facility.phone ?? '',
          licenseNumber: licence, registerId,
        }), registerId ? 'Register ID saved.' : 'Register ID removed.');
      }}>
        <label htmlFor="fd-register">Master Facility Register ID</label>
        <div className="input-row">
          <input id="fd-register" name="register" maxLength={60} pattern="[A-Za-z0-9_\-]*" defaultValue={facility.registerId ?? ''} disabled={busy} />
          <button className="button" disabled={busy}>Save</button>
        </div>
        <p className="hint">Not sure of the ID? <a href="https://mfrpublic.moh.gov.et/" target="_blank" rel="noreferrer">Look it up in the register</a>.
          Leave it empty and save to remove it.</p>
      </form>
    </section>
    {error && <div className="banner error" role="alert">{error}</div>}

    {isPharmacy ? <section className="card" data-testid="pharmacy-setup"><h2>Pharmacy setup</h2>
      <p className="muted">A pharmacy keeps no charts, so it has no record or workflow settings. It needs its EFDA licence
        number and at least one pharmacist.</p>
      <p className={licence ? 'refill-status ok' : 'refill-status denied'} data-testid="pharmacy-ready">{licence
        ? 'Can receive electronic prescriptions. Patients find it when they choose a pharmacy.'
        : 'Not receiving prescriptions yet: add its EFDA licence number.'}</p>
      <form className="form" onSubmit={(event) => {
        event.preventDefault();
        const next = String(new FormData(event.currentTarget).get('licence') ?? '').trim();
        void act(async () => {
          await adminApi.updateFacility(facility.id, {
            name: facility.name, type: facility.type, ownership: facility.ownership, region: facility.region, city: facility.city,
            subCity: facility.subCity ?? '', addressLine: facility.addressLine ?? '', phone: facility.phone ?? '',
            licenseNumber: next,
          });
          setLicence(next);
        }, next ? 'Licence number saved.' : 'Licence number removed.');
      }}>
        <label htmlFor="ph-licence">EFDA licence number</label>
        <div className="input-row">
          <input id="ph-licence" name="licence" maxLength={60} defaultValue={licence} disabled={busy} />
          <button className="button" disabled={busy}>Save</button>
        </div>
      </form>
      <h3>The pharmacy's login</h3>
      <p>Open <strong>Organizations</strong> → <strong>{organizationName ?? 'this pharmacy'}</strong> → <strong>Invite someone
        by email</strong> and invite the <strong>Pharmacy manager</strong>, the pharmacist in charge. That is the store's
        login: it sees the prescriptions sent here and invites its own pharmacists from its Organization page. Pharmacy
        staff never see patients' health records.</p>
    </section> : <>
    <section className="card" data-testid="record-system"><h2>Facility-wide record defaults</h2>
      <p className="muted">Workflow overrides below take precedence. Changing these defaults does not clear saved overrides.</p>
      <form className="form" onSubmit={(event) => {
        event.preventDefault(); const f = new FormData(event.currentTarget);
        void act(() => adminApi.saveConnection(facility.id, {
          recordSystem: String(f.get('system')) as Connection['recordSystem'],
          externalSystemName: system === 'EXTERNAL' ? String(f.get('emr') ?? '').trim() || null : connection.externalSystemName,
          autoReleaseResults: f.get('release') === 'on',
        }), 'Saved.');
      }}>
        <fieldset className="options"><legend>Where are charts kept?</legend>
          <label className="option"><input type="radio" name="system" value="MYCHART" checked={system === 'MYCHART'}
            onChange={() => setSystem('MYCHART')} disabled={busy} />
            <span><strong>In MyChart</strong><span className="muted">Doctors here use the MyChart clinic workspace.</span></span></label>
          <label className="option"><input type="radio" name="system" value="EXTERNAL" checked={system === 'EXTERNAL'}
            onChange={() => setSystem('EXTERNAL')} disabled={busy} />
            <span><strong>In its own EMR</strong><span className="muted">The EMR sends records to MyChart, where they are read-only.
              Patients see them alongside everything else.</span></span></label>
        </fieldset>
        {system === 'EXTERNAL' && <>
          <label htmlFor="emr-name">EMR name</label>
          <input id="emr-name" name="emr" maxLength={80} placeholder="e.g. Tena Care, Orbit Health"
            defaultValue={connection.externalSystemName ?? ''} disabled={busy} />
        </>}
        <label className="option"><input type="checkbox" name="release" defaultChecked={connection.autoReleaseResults} disabled={busy} />
          <span><strong>Release final lab results automatically</strong><span className="muted">Patients see them as soon as they arrive.
            Otherwise a doctor releases each one in MyChart.</span></span></label>
        <div className="actions"><button className="button primary" disabled={busy}>Save</button></div>
      </form>
    </section>

    {connection.capabilities && <section className="card"><h2>Workflow authority</h2>
      <p className="muted">Overrides the facility-wide defaults. Imported records stay read-only.
        Disabling a workflow stops new work, not access to existing records or financial reconciliation.
        Independent native records without a facility are not reassigned by these settings.</p>
      <form className="form" key={JSON.stringify(connection.capabilities)} onSubmit={(event) => {
        event.preventDefault(); const f = new FormData(event.currentTarget);
        const authority = (name: keyof FacilityCapabilities) => String(f.get(name)) as WorkflowAuthority;
        void act(() => adminApi.saveCapabilities(facility.id, {
          clinical: authority('clinical'), scheduling: authority('scheduling'), refills: authority('refills'), billing: authority('billing'),
          results: authority('results'),
        }), 'Workflow authority saved.');
      }}>
        {(['clinical', 'results', 'scheduling', 'refills', 'billing'] as const).map((workflow) => <div key={workflow}>
          <label htmlFor={`authority-${workflow}`}>{workflow === 'clinical' ? 'Clinical records (health issues, allergies, medications, visits)'
            : workflow === 'results' ? 'Test results' : workflow === 'refills' ? 'Refill requests' : workflow === 'billing' ? 'Billing' : 'Scheduling'}</label>
          <select id={`authority-${workflow}`} name={workflow} defaultValue={connection.capabilities?.[workflow]} disabled={busy}>
            <option value="NATIVE">Native — MyChart</option>
            {workflow !== 'billing' && <option value="EXTERNAL">External — institution system</option>}
            <option value="DISABLED">Disabled</option>
          </select>
        </div>)}
        <p className="hint">For a facility with its own laboratory system, set Test results to External and keep the rest Native.
          MyChart doctors can't enter results for a facility whose own system sends them.</p>
        <p className="hint">External invoice processing is not implemented and cannot be enabled.</p>
        <div className="actions"><button className="button primary" disabled={busy}>Save workflow authority</button></div>
      </form>
    </section>}

    {external && <section className="card" data-testid="integration-keys"><h2>EMR connection keys</h2>
      <p>The EMR (or its integration engine) sends FHIR R4 bundles to <code>{endpoint}</code> with a key in the header
        <code> Authorization: Bearer …</code>. Give each key to the facility's IT team over a secure channel.</p>
      {issued && <div className="banner warn" role="status" data-testid="issued-key">
        <p><strong>Copy this key now.</strong> It will not be shown again.</p>
        <p><code className="two-step-key">{issued}</code></p>
        <div className="actions"><button className="button small" onClick={() => void navigator.clipboard?.writeText(issued)}>Copy</button>
          <button className="button small" onClick={() => setIssued(null)}>I've saved it</button></div></div>}
      {keys.length === 0 ? <p className="muted">No keys yet.</p> : <ul className="rows">{keys.map((k) => <li key={k.id}>
        <span><strong>{k.name}</strong><span className="muted"><code>{k.keyPrefix}…</code> · created {shortDate(k.createdAt)}
          {k.lastUsedAt ? ` · last used ${shortDate(k.lastUsedAt)}` : ' · not used yet'}</span></span>
        <span className="row-end">{k.revokedAt ? <span className="badge danger">Revoked</span>
          : <ConfirmButton disabled={busy} label="Revoke" question={`Revoke ${k.name}? The EMR stops sending records until it gets a new key.`}
            confirmLabel="Revoke" onConfirm={() => void act(() => adminApi.revokeKey(facility.id, k.id), 'Key revoked.')} />}</span></li>)}</ul>}
      <form className="form inline-form" onSubmit={(event) => {
        event.preventDefault(); const el = event.currentTarget; const name = String(new FormData(el).get('name')).trim();
        void act(async () => { const created = await adminApi.issueKey(facility.id, name); setIssued(created.key); el.reset(); });
      }}>
        <label htmlFor="key-name">New key for</label>
        <input id="key-name" name="name" required maxLength={80} placeholder={connection.externalSystemName ?? 'EMR name'} disabled={busy} />
        <div className="actions"><button className="button primary" disabled={busy}>Create key</button></div>
      </form>
    </section>}

    <section className="card" data-testid="synchronization"><h2>Synchronization history</h2>
      <p className="muted">Latest 50 attempts and 100 resource versions. To retry, the source system resubmits its original bundle.
        Identical resources are safe to replay; stale or ambiguous updates are rejected. Raw payloads are not retained, and no automatic source polling is configured.</p>
      <button className="button small" disabled={busy} onClick={() => setVersion((v) => v + 1)}>Refresh history</button>
      {synchronizationError ? <div className="banner error" role="alert">{synchronizationError}</div> : !synchronization ? <Loading /> : <>
        {synchronization.attempts.length === 0 ? <p className="muted">No import attempts yet.</p>
          : <ul className="rows">{synchronization.attempts.map((attempt) => <li key={attempt.id}>
            <span><strong>{attempt.bundleType} · {attempt.status}</strong>
              <span className="muted">{new Date(attempt.startedAt).toLocaleString()} · {attempt.accepted} accepted · {attempt.rejected} rejected</span>
              {attempt.errorCode && <span className="muted">Error: {attempt.errorCode}</span>}
              <span className="muted">Attempt {attempt.id}{attempt.finishedAt ? ` · finished ${new Date(attempt.finishedAt).toLocaleString()}` : ' · completion not recorded'}</span>
            </span></li>)}</ul>}
        {synchronization.resources.length > 0 && <><h3>Source freshness</h3><ul className="rows">{synchronization.resources.map((resource) =>
          <li key={`${resource.resourceType}/${resource.externalId}`}><span><strong>{resource.resourceType}/{resource.externalId}</strong>
            <span className="muted">Version {resource.version ?? 'not supplied'} · source updated {resource.sourceUpdatedAt ? new Date(resource.sourceUpdatedAt).toLocaleString() : 'not supplied'}</span>
            <span className="muted">Imported {new Date(resource.importedAt).toLocaleString()}</span></span></li>)}</ul></>}
      </>}
    </section>

    <section className="card"><h2>MyChart doctors who work here</h2>
      <p className="muted">{external ? 'When the EMR names one of these doctors (by email), they get access to that patient in MyChart.'
        : 'Doctors listed here appear under this facility for patients.'}</p>
      {doctors.length === 0 ? <p className="muted">None yet.</p> : <ul className="rows">{doctors.map((d) => <li key={d.id}>
        <span><strong>{d.displayName}</strong></span>
        <span className="row-end"><button className="button small" disabled={busy}
          onClick={() => void act(() => adminApi.unaffiliate(facility.id, d.id), `${d.displayName} removed.`)}>Remove</button></span></li>)}</ul>}
      {directory.filter((d) => !doctors.some((x) => x.id === d.id)).length > 0 && <form className="form inline-form" onSubmit={(event) => {
        event.preventDefault(); const id = String(new FormData(event.currentTarget).get('doctor'));
        const doctor = directory.find((d) => d.id === id);
        void act(() => adminApi.affiliate(facility.id, id), `${doctor?.displayName ?? 'Doctor'} added.`);
      }}>
        <label htmlFor="add-doctor">Add a doctor</label>
        <select id="add-doctor" name="doctor" disabled={busy}>{directory.filter((d) => !doctors.some((x) => x.id === d.id))
          .map((d) => <option key={d.id} value={d.id}>{d.displayName} ({d.email})</option>)}</select>
        <div className="actions"><button className="button primary" disabled={busy}>Add</button></div>
      </form>}
    </section>
    </>}
  </div>;
}
