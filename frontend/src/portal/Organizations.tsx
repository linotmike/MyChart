import { FormEvent, useEffect, useState } from 'react';
import {
  Facility, FacilityContact, Membership, OrganizationDetail, OrganizationKind, OrganizationMember, OrganizationRole,
  OrganizationSummary, PendingInvitation, OrganizationDoctor, adminApi, organizationApi, organizationDoctorsApi, staffInvitationApi,
} from '../api';
import { ConfirmButton, EmptyCard, Loading, PageTitle, errorText } from './PatientPortal';
import { Icon } from './icons';
import { t } from '../i18n';

const KINDS: { id: OrganizationKind; label: string }[] = [
  { id: 'HEALTH_SYSTEM', label: 'Health system or group' }, { id: 'HOSPITAL', label: 'Hospital' }, { id: 'CLINIC', label: 'Clinic' },
  { id: 'HEALTH_CENTER', label: 'Health center' }, { id: 'LABORATORY', label: 'Laboratory' }, { id: 'PHARMACY', label: 'Pharmacy' },
  { id: 'DIAGNOSTIC_IMAGING', label: 'Diagnostic imaging' }, { id: 'OTHER', label: 'Other' },
];
const ROLES: { id: OrganizationRole; label: string; help: string }[] = [
  { id: 'ADMIN', label: 'Administrator', help: 'Manages members, facility contacts and bills, and can work the front desk' },
  { id: 'CLINICIAN', label: 'Clinician', help: '' },
  { id: 'FRONT_DESK', label: 'Front desk', help: 'Registers patients, books them with doctors here, bills and takes cash or card payments' },
  { id: 'BILLING', label: 'Billing', help: 'Manages institutional bills for patients already accessible' },
  { id: 'PHARMACIST', label: 'Pharmacist', help: 'At a pharmacy: receives prescriptions sent there, prices them and hands medicine over' },
];
/** A pharmacy is a store: its manager (the pharmacist in charge) and its pharmacists. */
const PHARMACY_ROLES: { id: OrganizationRole; label: string; help: string }[] = [
  { id: 'ADMIN', label: 'Pharmacy manager', help: 'The pharmacist in charge: invites pharmacists and does everything a pharmacist does' },
  { id: 'PHARMACIST', label: 'Pharmacist', help: 'Receives prescriptions sent here, prices them and hands medicine over' },
];
const rolesFor = (kind?: OrganizationKind) => kind === 'PHARMACY' ? PHARMACY_ROLES : ROLES.filter((r) => r.id !== 'PHARMACIST');
const kindLabel = (kind: OrganizationKind) => KINDS.find((k) => k.id === kind)?.label ?? kind;
const roleLabel = (role: OrganizationRole, kind?: OrganizationKind) =>
  [...rolesFor(kind), ...ROLES].find((r) => r.id === role)?.label ?? role;

/** Platform administrators: every organization, create one, and assign facilities to it. */
export function AdminOrganizations({ notify }: { notify: (text: string) => void }) {
  const [list, setList] = useState<OrganizationSummary[] | null>(null);
  const [openId, setOpenId] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [version, setVersion] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    organizationApi.list(controller.signal).then(setList)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [version]);

  async function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const f = new FormData(event.currentTarget);
    setBusy(true); setError('');
    try {
      const created = await organizationApi.create(String(f.get('name') ?? '').trim(), f.get('kind') as OrganizationKind);
      notify(t('{0} added.', { 0: String(created.name) })); setAdding(false); setOpenId(created.id); setVersion((v) => v + 1);
    } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  }

  if (openId) return <OrganizationPanel organizationId={openId} platformAdmin notify={notify}
    back={() => { setOpenId(null); setVersion((v) => v + 1); }} />;

  return <div>
    <PageTitle back={false} title={t('Organizations')} icon="users">
      <button className="button primary" onClick={() => setAdding(!adding)}><Icon name="plus" size={18} />{t('Add an organization')}</button>
    </PageTitle>
    <p className="muted">{t('An organization runs one or more facilities and has its own administrators. They manage their members and their facilities\' contact details, and cannot see any other organization.')}</p>
    {error && <div className="banner error" role="alert">{error}</div>}
    {adding && <section className="card"><h2>{t('Add an organization')}</h2>
      <form className="form" onSubmit={(event) => void create(event)}>
        <label htmlFor="org-name">{t('Name')}</label><input id="org-name" name="name" required maxLength={160} disabled={busy} placeholder={t('e.g. Synthetic Health Group')} />
        <label htmlFor="org-kind">{t('Kind')}</label>
        <select id="org-kind" name="kind" disabled={busy}>{KINDS.map((k) => <option key={k.id} value={k.id}>{t(String(k.label))}</option>)}</select>
        <div className="actions"><button className="button primary" disabled={busy}>{t('Add')}</button>
          <button type="button" className="button" onClick={() => setAdding(false)}>{t('Cancel')}</button></div>
      </form></section>}
    {list === null ? (!error && <Loading />) : list.length === 0
      ? <EmptyCard icon="users" title={t('No organizations yet')} text={t('Adding a facility also adds an organization for it.')} />
      : <section className="card"><ul className="rows">{list.map((o) => <li key={o.id} data-testid="organization-row">
        <span><strong>{o.name}</strong><span className="muted">{kindLabel(o.kind)} · {o.facilityCount} {o.facilityCount === 1 ? t('facility') : t('facilities')}
          · {o.adminCount === 0 ? t('No administrator yet') : `${o.adminCount} ${o.adminCount === 1 ? 'administrator' : 'administrators'}`}
          {o.status === 'SUSPENDED' ? ` · ${t('Suspended')}` : ''}</span></span>
        <span className="row-end"><button className="button small" onClick={() => setOpenId(o.id)}>{t('Open')}</button></span>
      </li>)}</ul></section>}
  </div>;
}

/** Doctors and staff who administer one or more organizations. */
export function MyOrganization({ memberships, notify, me }: { memberships: Membership[]; notify: (text: string) => void; me?: string }) {
  const administered = memberships.filter((m) => m.role === 'ADMIN');
  const [chosen, setChosen] = useState(administered[0]?.organizationId ?? null);
  if (!chosen) return <EmptyCard icon="users" title={t('No organization')} text={t('You are not an administrator of an organization.')} />;
  return <div>
    {administered.length > 1 && <div className="form inline-form"><label htmlFor="org-pick">{t('Organization')}</label>
      <select id="org-pick" value={chosen} onChange={(event) => setChosen(event.target.value)}>
        {administered.map((m) => <option key={m.organizationId} value={m.organizationId}>{m.organizationName}</option>)}</select></div>}
    <OrganizationPanel key={chosen} organizationId={chosen} platformAdmin={false} notify={notify} me={me} />
  </div>;
}

function OrganizationPanel({ organizationId, platformAdmin, notify, back, me }: {
  me?: string;
  organizationId: string; platformAdmin: boolean; notify: (text: string) => void; back?: () => void;
}) {
  const [detail, setDetail] = useState<OrganizationDetail | null>(null);
  const [members, setMembers] = useState<OrganizationMember[]>([]);
  const [pending, setPending] = useState<PendingInvitation[]>([]);
  const [doctors, setDoctors] = useState<OrganizationDoctor[]>([]);
  const [allFacilities, setAllFacilities] = useState<Facility[]>([]);
  const [editing, setEditing] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [version, setVersion] = useState(0);
  useEffect(() => {
    const controller = new AbortController(); const s = controller.signal;
    Promise.all([organizationApi.detail(organizationId, s), organizationApi.members(organizationId, s),
      platformAdmin ? adminApi.facilities(s).then((page) => page.content) : Promise.resolve([] as Facility[])])
      .then(([d, m, f]) => { setDetail(d); setMembers(m); setAllFacilities(f); })
      .then(() => staffInvitationApi.pending(organizationId, s).then(setPending).catch(() => setPending([])))
      .then(() => organizationDoctorsApi.list(organizationId, s).then(setDoctors).catch(() => setDoctors([])))
      .catch((failure: unknown) => { if (!s.aborted) setError(errorText(failure)); });
    return () => controller.abort();
  }, [organizationId, platformAdmin, version]);

  const run = async (work: () => Promise<void>, done: string) => {
    setBusy(true); setError('');
    try { await work(); notify(done); setVersion((v) => v + 1); return true; }
    catch (failure) { setError(errorText(failure)); return false; } finally { setBusy(false); }
  };

  async function add(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const f = new FormData(form);
    const email = String(f.get('email') ?? '').trim();
    if (await run(() => organizationApi.addMember(organizationId, email, f.get('role') as OrganizationRole), t('{0} added.', { 0: String(email) }))) form.reset();
  }

  async function invite(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const f = new FormData(form);
    const email = String(f.get('email') ?? '').trim();
    if (await run(() => staffInvitationApi.invite(organizationId, email, f.get('role') as OrganizationRole).then(() => undefined),
      t('Invitation sent to {0}.', { 0: String(email) }))) form.reset();
  }

  async function saveContact(event: FormEvent<HTMLFormElement>, facility: Facility) {
    event.preventDefault();
    const f = new FormData(event.currentTarget);
    const value = (name: string) => String(f.get(name) ?? '').trim();
    const contact: FacilityContact = { phone: value('phone'), subCity: value('subCity'), addressLine: value('addressLine') };
    if (await run(() => organizationApi.saveContact(organizationId, facility.id, contact), t('Contact details saved.'))) setEditing(null);
  }

  if (!detail) return error ? <div className="banner error" role="alert">{error}</div> : <Loading />;
  const elsewhere = allFacilities.filter((f) => f.organizationId !== organizationId);

  return <div>
    <PageTitle back={false} title={detail.name} icon="users">
      {back && <button className="button" onClick={back}>{t('All organizations')}</button>}
    </PageTitle>
    <p className="muted">{kindLabel(detail.kind)}{detail.status === 'SUSPENDED' ? ` · ${t('Suspended: its administrators cannot make changes')}` : ''}</p>
    {error && <div className="banner error" role="alert">{error}</div>}

    <section className="card"><h2>{t('Facilities')}</h2>
      {detail.facilities.length === 0 ? <p className="muted">{t('No facilities yet.')}</p>
        : <ul className="rows">{detail.facilities.map((f) => <li key={f.id} data-testid="organization-facility">
          {editing === f.id ? <form className="form grow" onSubmit={(event) => void saveContact(event, f)}>
            <strong>{f.name}</strong>
            <div className="two-col"><div><label htmlFor={`ph-${f.id}`}>{t('Phone')}</label>
              <input id={`ph-${f.id}`} name="phone" type="tel" maxLength={30} defaultValue={f.phone ?? ''} disabled={busy} /></div>
              <div><label htmlFor={`sc-${f.id}`}>{t('Sub-city')}</label>
                <input id={`sc-${f.id}`} name="subCity" maxLength={80} defaultValue={f.subCity ?? ''} disabled={busy} /></div></div>
            <label htmlFor={`ad-${f.id}`}>{t('Address')}</label>
            <input id={`ad-${f.id}`} name="addressLine" maxLength={200} defaultValue={f.addressLine ?? ''} disabled={busy} />
            <div className="actions"><button className="button primary" disabled={busy}>{t('Save')}</button>
              <button type="button" className="button" onClick={() => setEditing(null)}>{t('Cancel')}</button></div>
          </form> : <>
            <span><strong>{f.name}</strong><span className="muted">{[f.subCity, f.city].filter(Boolean).join(', ')}
              {f.phone ? ` · ${f.phone}` : ''}{f.recordSystem === 'EXTERNAL' ? ` · ${t('Connected{0}', { 0: String(f.externalSystemName ? ` (${f.externalSystemName})` : '') })}` : ` · ${t('Charts in MyChart')}`}
              {f.status === 'SUSPENDED' ? ` · ${t('Suspended')}` : ''}</span></span>
            <span className="row-end"><button className="button small" disabled={busy} onClick={() => setEditing(f.id)}>{t('Edit contact details')}</button></span>
          </>}
        </li>)}</ul>}
      {platformAdmin && elsewhere.length > 0 && <form className="form inline-form" onSubmit={(event) => {
        event.preventDefault();
        const facilityId = String(new FormData(event.currentTarget).get('facility') ?? '');
        const name = elsewhere.find((f) => f.id === facilityId)?.name ?? 'Facility';
        void run(() => organizationApi.moveFacility(facilityId, organizationId), t('{0} now belongs to {1}.', { 0: String(name), 1: String(detail.name) }));
      }}>
        <label htmlFor="org-move">{t('Move a facility here')}</label>
        <select id="org-move" name="facility" disabled={busy}>{elsewhere.map((f) => <option key={f.id} value={f.id}>{f.name}</option>)}</select>
        <button className="button" disabled={busy}>{t('Move')}</button>
        <p className="muted">{t('Its current organization\'s administrators stop managing it.')}</p>
      </form>}
    </section>

    {detail.kind !== 'PHARMACY' && <section className="card" data-testid="organization-doctors"><h2>{t('Doctors')}</h2>
      <p className="muted">{t('Approved MyChart doctors who work here. The front desk books patients with them, and patients see them under this hospital. Working here opens no patient record by itself.')}</p>
      {doctors.length === 0 ? <p className="muted">{t('No doctors yet.')}</p> : <ul className="rows">{doctors.map((d) => <li key={d.id} data-testid="organization-doctor">
        <span><strong>{d.name}</strong><span className="muted">{d.email ? `${d.email} · ` : ''}{d.facilities.map((f) => f.name).join(', ')}</span></span>
        <span className="row-end">{d.facilities.map((f) => <ConfirmButton key={f.id} disabled={busy}
          label={d.facilities.length > 1 ? t('Remove from {0}', { 0: String(f.name) }) : t('Remove')} confirmLabel={t('Remove')}
          question={t('Remove {0} from {1}? Patients they already have stay with them.', { 0: String(d.name), 1: String(f.name) })}
          onConfirm={() => void run(() => organizationDoctorsApi.remove(organizationId, d.id, f.id), t('{0} removed from {1}.', { 0: String(d.name), 1: String(f.name) }))} />)}</span>
      </li>)}</ul>}
      {detail.facilities.some((f) => f.status === 'ACTIVE') && <form className="form" data-testid="invite-doctor" onSubmit={(event) => {
        event.preventDefault();
        const form = event.currentTarget;
        const f = new FormData(form);
        const email = String(f.get('email') ?? '').trim();
        void run(() => staffInvitationApi.inviteDoctor(organizationId, { email, displayName: String(f.get('name') ?? '').trim(),
          licenseNumber: String(f.get('licence') ?? '').trim(), facilityId: String(f.get('facility') ?? '') }), t('Invitation sent to {0}.', { 0: String(email) }))
          .then((ok) => { if (ok) form.reset(); });
      }}>
        <h3>{t('Invite a doctor')}</h3>
        <p className="muted">{t('For your own doctors. You confirm their licence; they get an email to set up their MyChart doctor account and start working here straight away. A doctor who already applied to MyChart uses the same email and password.')}</p>
        <div className="two-col"><div><label htmlFor="idoc-name">{t('Name as patients see it')}</label>
          <input id="idoc-name" name="name" required maxLength={120} placeholder={t('e.g. Dr. Almaz Bekele · Internal medicine')} disabled={busy} /></div>
          <div><label htmlFor="idoc-email">{t('Email')}</label>
            <input id="idoc-email" name="email" type="email" required maxLength={254} disabled={busy} /></div></div>
        <div className="two-col"><div><label htmlFor="idoc-licence">{t('Licence number you checked')}</label>
          <input id="idoc-licence" name="licence" required maxLength={60} disabled={busy} /></div>
          <div><label htmlFor="idoc-facility">{t('Works at')}</label>
            <select id="idoc-facility" name="facility" disabled={busy}>
              {detail.facilities.filter((f) => f.status === 'ACTIVE').map((f) => <option key={f.id} value={f.id}>{f.name}</option>)}</select></div></div>
        <div className="actions"><button className="button primary" disabled={busy}>{t('Invite doctor')}</button></div>
      </form>}
      {pending.some((i) => i.doctorName) && <><h3>{t('Doctors invited')}</h3><ul className="rows">{pending.filter((i) => i.doctorName).map((i) =>
        <li key={i.id} data-testid="pending-doctor"><span><strong>{i.doctorName}</strong><span className="muted">{i.email}{' · '}{t('waiting to accept')}</span></span>
          <span className="row-end"><ConfirmButton disabled={busy} label={t('Cancel invitation')} confirmLabel={t('Cancel it')}
            question={t('Cancel the invitation to {0}?', { 0: String(i.email) })}
            onConfirm={() => void run(() => staffInvitationApi.revoke(organizationId, i.id), t('Invitation cancelled.'))} /></span></li>)}</ul></>}
      {detail.facilities.some((f) => f.status === 'ACTIVE') && <details className="form">
        <summary>{t('Add a doctor who already has a MyChart account')}</summary>
        <form className="form" data-testid="add-doctor" onSubmit={(event) => {
          event.preventDefault();
          const form = event.currentTarget;
          const f = new FormData(form);
          const email = String(f.get('email') ?? '').trim();
          void run(() => organizationDoctorsApi.add(organizationId, email, String(f.get('facility') ?? '')), t('{0} added.', { 0: String(email) }))
            .then((ok) => { if (ok) form.reset(); });
        }}>
          <div className="two-col"><div><label htmlFor="doc-email">{t('Doctor\'s MyChart email')}</label>
            <input id="doc-email" name="email" type="email" required maxLength={254} disabled={busy} /></div>
            <div><label htmlFor="doc-facility">{t('Works at')}</label>
              <select id="doc-facility" name="facility" disabled={busy}>
                {detail.facilities.filter((f) => f.status === 'ACTIVE').map((f) => <option key={f.id} value={f.id}>{f.name}</option>)}</select></div></div>
          <div className="actions"><button className="button primary" disabled={busy}>{t('Add doctor')}</button></div>
        </form>
      </details>}
    </section>}

    <section className="card"><h2>{t('Members')}</h2>
      <p className="muted">{t('People with a MyChart doctor or staff account. Membership does not open any patient record: that still depends on each patient\'s care team.')}{' '}{detail.kind === 'PHARMACY'
          ? t('Pharmacy staff see only the prescriptions sent here, never patients\' health records.')
          : t('Front desk staff see the patients registered here: their details, visits here and bills, never their health records.')}</p>
      {members.length === 0 ? <p className="muted">{t('No members yet.')}{' '}{detail.kind === 'PHARMACY' ? t('Invite the pharmacy manager first.') : t('Add an administrator first.')}</p>
        : <ul className="rows">{members.map((m) => {
          const yourself = !!me && m.email.toLowerCase() === me.toLowerCase();
          const doctor = m.accountRole === 'PROVIDER';
          const choices = doctor
            ? [{ id: 'CLINICIAN' as OrganizationRole, label: 'Doctor' }, { id: 'ADMIN' as OrganizationRole, label: 'Doctor · Administrator' }]
            : rolesFor(detail.kind).filter((r) => r.id !== 'CLINICIAN' || m.role === 'CLINICIAN');
          const label = (role: OrganizationRole) => choices.find((c) => c.id === role)?.label ?? roleLabel(role, detail.kind);
          return <li key={m.id} data-testid="organization-member">
          <span><strong>{m.name ?? m.email}{yourself && <span className="chip">{t('You')}</span>}</strong>
            <span className="muted">{m.name ? `${m.email} · ` : ''}{doctor ? t('Doctor') : t('Staff')}{m.accountEnabled ? '' : ` · ${t('Account disabled')}`}</span></span>
          <span className="row-end member-actions">
            {yourself ? <span className="role-pill" data-testid="own-role">{label(m.role)}</span> : <>
              <label className="sr-only" htmlFor={`role-${m.id}`}>{t('Role for')}{' '}{m.email}</label>
              <select id={`role-${m.id}`} className="role-select" value={m.role} disabled={busy}
                onChange={(event) => {
                  const next = event.target.value as OrganizationRole;
                  const who = m.name ?? m.email;
                  if (!window.confirm(`Make ${who} ${label(next).toLowerCase()} instead of ${label(m.role).toLowerCase()}?`)) {
                    event.target.value = m.role;
                    return;
                  }
                  void run(() => organizationApi.changeRole(organizationId, m.id, next), t('{0} is now {1}.', { 0: String(who), 1: String(label(next).toLowerCase()) }));
                }}>
                {choices.map((r) => <option key={r.id} value={r.id}>{t(String(r.label))}</option>)}</select>
              <ConfirmButton disabled={busy} label={t('Remove')} confirmLabel={t('Remove')}
                question={doctor ? t('Remove {0} from {1}? They stop working here; their patients stay with them.', { 0: String(m.name ?? m.email), 1: String(detail.name) })
                  : t('Remove {0} from {1}?', { 0: String(m.email), 1: String(detail.name) })}
                onConfirm={() => void run(() => organizationApi.removeMember(organizationId, m.id), t('{0} removed.', { 0: String(m.name ?? m.email) }))} />
            </>}
          </span>
                </li>;
        })}</ul>}
      <form className="form" onSubmit={(event) => void invite(event)} data-testid="invite-staff">
        <h3>{t('Invite someone by email')}</h3>
        <p className="muted">{t('They get a link to set up a MyChart staff account, or to join with the account they already have.')}</p>
        <div className="two-col"><div><label htmlFor="inv-email">{t('Email')}</label>
          <input id="inv-email" name="email" type="email" required maxLength={254} disabled={busy} /></div>
          <div><label htmlFor="inv-role">{t('Role')}</label>
            <select id="inv-role" name="role" disabled={busy} key={detail.kind}
              defaultValue={!members.some((m) => m.role === 'ADMIN') ? 'ADMIN' : detail.kind === 'PHARMACY' ? 'PHARMACIST' : 'FRONT_DESK'}>
              {rolesFor(detail.kind).map((r) => <option key={r.id} value={r.id}>{t(String(r.label))}</option>)}</select></div></div>
        {detail.kind === 'PHARMACY' ? <p className="hint">{t('Start with the')}{' '}<strong>{t('Pharmacy manager')}</strong>{t(', the store\'s own login. They can then invite their pharmacists from their own Organization page.')}</p>
          : <p className="hint">{t('Start with an')}{' '}<strong>{t('Administrator')}</strong>{t(', the hospital\'s own login. They can then invite front desk staff and add the hospital\'s doctors from their own Organization page.')}</p>}
        <div className="actions"><button className="button primary" disabled={busy}>{t('Send invitation')}</button></div>
      </form>
      {pending.some((i) => !i.doctorName) && <><h3>{t('Waiting to accept')}</h3><ul className="rows">{pending.filter((i) => !i.doctorName).map((i) => <li key={i.id} data-testid="pending-invitation">
        <span><strong>{i.email}</strong><span className="muted">{t(String(roleLabel(i.role, detail.kind)))}{' · '}{t('link expires')}{' '}{new Date(i.expiresAt).toLocaleString()}</span></span>
        <span className="row-end"><ConfirmButton disabled={busy} label={t('Cancel invitation')} confirmLabel={t('Cancel it')}
          question={t('Cancel the invitation to {0}?', { 0: String(i.email) })}
          onConfirm={() => void run(() => staffInvitationApi.revoke(organizationId, i.id), t('Invitation cancelled.'))} /></span>
      </li>)}</ul></>}
      <form className="form" onSubmit={(event) => void add(event)}>
        <h3>{t('Add an existing account')}</h3>
        <div className="two-col"><div><label htmlFor="mem-email">{t('Email of their MyChart account')}</label>
          <input id="mem-email" name="email" type="email" required maxLength={254} disabled={busy} /></div>
          <div><label htmlFor="mem-role">{t('Role')}</label>
            <select id="mem-role" name="role" disabled={busy} defaultValue={members.length === 0 ? 'ADMIN' : 'CLINICIAN'}>
              {rolesFor(detail.kind).map((r) => <option key={r.id} value={r.id}>{t(String(r.label))}{r.help ? ` (${r.help.toLowerCase()})` : ''}</option>)}</select></div></div>
        <div className="actions"><button className="button primary" disabled={busy}>{t('Add member')}</button></div>
      </form>
    </section>
    {platformAdmin && <section className="card"><h2>{t('Status')}</h2>
      {detail.status === 'ACTIVE'
        ? <ConfirmButton disabled={busy} label={t('Suspend organization')} confirmLabel={t('Suspend')}
          question={t('Its administrators will not be able to make changes. Facilities keep working.')}
          onConfirm={() => void run(() => organizationApi.setStatus(organizationId, 'suspend'), t('Organization suspended.'))} />
        : <button className="button" disabled={busy} onClick={() => void run(() => organizationApi.setStatus(organizationId, 'activate'), t('Organization reactivated.'))}>{t('Reactivate')}</button>}
    </section>}
  </div>;
}
