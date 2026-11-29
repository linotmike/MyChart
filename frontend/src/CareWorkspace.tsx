import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { ApiError, careApi, type Appointment, type AvailabilityWindow, type Encounter,
  type Page, type Patient, type Provider, type Session, type Slot, type Staff } from './api';
import { DoctorDashboard } from './DoctorDashboard';

type Work = () => Promise<string | void>;
type Run = (work: Work) => Promise<boolean>;
type Fail = (error: unknown) => void;
const label = (patient: Patient) => `${patient.givenName} ${patient.familyName}`;
const value = (form: FormData, key: string) => String(form.get(key) ?? '').trim();
const iso = (form: FormData, key: string) => new Date(value(form, key)).toISOString();
const days = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'];

async function submit(event: FormEvent<HTMLFormElement>, run: Run, work: (form: FormData) => Promise<string | void>) {
  event.preventDefault();
  const form = event.currentTarget;
  const fields = new FormData(form);
  if (await run(() => work(fields))) form.reset();
}

function Schedule({ provider, run, busy, refresh, fail }: {
  provider: Provider; run: Run; busy: boolean; refresh: number; fail: Fail;
}) {
  const [windows, setWindows] = useState<AvailabilityWindow[] | null>(null);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    setWindows(null); setFailed(false);
    careApi.availability(provider.id, controller.signal).then(setWindows).catch((error: unknown) => {
      if (!controller.signal.aborted) { setFailed(true); fail(error); }
    });
    return () => controller.abort();
  }, [provider.id, refresh, fail]);
  return <section className="panel">
    <div className="panel-heading"><div><h2>Schedule: {provider.displayName}</h2>
      <p>Weekly times use Africa/Addis_Ababa. Time-off inputs use your device timezone.</p></div></div>
    {windows === null ? <p className="state" role="status">{failed ? 'Availability unavailable. Refresh to retry.' : 'Loading availability...'}</p> : <>
      <div className="state">{windows.length === 0 && <p>No weekly availability published.</p>}
        {windows.map((window, index) => <p key={index}>{window.dayOfWeek}: {window.startTime} - {window.endTime}{' '}
          <button className="button secondary" disabled={busy} onClick={() => void run(() =>
            careApi.replaceAvailability(provider.id, windows.filter((_, i) => i !== index)))}>Remove window</button></p>)}
      </div>
      <form className="onboarding-form" onSubmit={(event) => void submit(event, run, async (form) => {
        await careApi.replaceAvailability(provider.id, [...windows, {
          dayOfWeek: value(form, 'day'), startTime: value(form, 'start'), endTime: value(form, 'end'),
        }]);
      })}>
        <label>Day<select name="day" disabled={busy}>{days.map((day) => <option key={day}>{day}</option>)}</select></label>
        <label>Start time<input name="start" type="time" required disabled={busy} /></label>
        <label>End time<input name="end" type="time" required disabled={busy} /></label>
        <button className="button secondary" disabled={busy}>Add availability window</button>
      </form>
    </>}
    <form className="onboarding-form" onSubmit={(event) => void submit(event, run, async (form) => {
      await careApi.timeOff(provider.id, iso(form, 'start'), iso(form, 'end'));
    })}>
      <h3>Block time off</h3>
      <label>Time off starts<input name="start" type="datetime-local" required disabled={busy} /></label>
      <label>Time off ends<input name="end" type="datetime-local" required disabled={busy} /></label>
      <button className="button secondary" disabled={busy}>Add time off</button>
    </form>
  </section>;
}

function Booking({ patient, providers, appointments, run, busy, refresh, fail }: {
  patient: Patient; providers: Provider[]; appointments: Appointment[];
  run: Run; busy: boolean; refresh: number; fail: Fail;
}) {
  const [providerId, setProviderId] = useState(providers[0]?.id ?? '');
  const [date, setDate] = useState('');
  const [slots, setSlots] = useState<Slot[] | null>(null);
  const [loading, setLoading] = useState(false);
  const [selected, setSelected] = useState('');
  const [appointmentId, setAppointmentId] = useState('');
  const validProviderId = providers.some((provider) => provider.id === providerId) ? providerId : providers[0]?.id ?? '';
  useEffect(() => {
    const controller = new AbortController();
    setSlots(null); setSelected('');
    if (!validProviderId || !date) { setLoading(false); return () => controller.abort(); }
    setLoading(true);
    careApi.slots(validProviderId, date, controller.signal).then(setSlots).catch((error: unknown) => {
      if (!controller.signal.aborted) fail(error);
    }).finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [validProviderId, date, refresh, fail]);
  const future = appointments.filter((appointment) => appointment.status === 'SCHEDULED'
    && appointment.providerId === validProviderId && new Date(appointment.startsAt).getTime() > Date.now());
  const validAppointmentId = future.some((appointment) => appointment.id === appointmentId) ? appointmentId : '';
  if (providers.length === 0) return <p className="state">No provider currently permits you to book for this patient.</p>;
  return <form className="onboarding-form" onSubmit={(event) => {
    event.preventDefault();
    void run(async () => {
      if (!selected) throw new Error('Choose an available slot.');
      if (validAppointmentId) await careApi.reschedule(patient.id, validAppointmentId, selected);
      else await careApi.book(patient.id, validProviderId, selected);
    });
  }}>
    <h3>Book or reschedule</h3>
    <label>Booking provider<select value={validProviderId} disabled={busy}
      onChange={(event) => { setProviderId(event.target.value); setAppointmentId(''); }}>
      {providers.map((provider) => <option key={provider.id} value={provider.id}>{provider.displayName}</option>)}
    </select></label>
    <label>Booking action<select value={validAppointmentId} disabled={busy} onChange={(event) => setAppointmentId(event.target.value)}>
      <option value="">Book a new appointment</option>
      {future.map((appointment) => <option key={appointment.id} value={appointment.id}>
        Reschedule {new Date(appointment.startsAt).toLocaleString()}</option>)}
    </select></label>
    <label>Slot date (Addis Ababa)<input type="date" value={date} required disabled={busy} onChange={(event) => setDate(event.target.value)} /></label>
    {loading && <p role="status">Loading available slots...</p>}
    {slots?.length === 0 && <p>No available slots on this date.</p>}
    {slots && slots.length > 0 && <label>Available slot (device timezone)<select value={selected} required disabled={busy}
      onChange={(event) => setSelected(event.target.value)}>
      <option value="">Choose a slot</option>
      {slots.map((slot) => <option key={slot.startsAt} value={slot.startsAt}>{new Date(slot.startsAt).toLocaleString()}</option>)}
    </select></label>}
    <button className="button secondary" disabled={busy || loading || !selected}>{validAppointmentId ? 'Reschedule appointment' : 'Book appointment'}</button>
  </form>;
}

function ReviewFlagForm({ patient, providers, appointments, run, busy }: {
  patient: Patient; providers: Provider[]; appointments: Appointment[]; run: Run; busy: boolean;
}) {
  const [selected, setSelected] = useState(providers[0]?.id ?? '');
  const provider = providers.find((value) => value.id === selected) ?? providers[0];
  if (!provider) return null;
  return <form className="onboarding-form" onSubmit={(event) => void submit(event, run, async (form) => {
    await careApi.flag(provider.id, patient.id, value(form, 'priority'), value(form, 'summary'),
      value(form, 'details'), value(form, 'appointment') || undefined);
    return 'Item flagged for doctor review.';
  })}>
    <h3>Flag information for doctor review</h3>
    <label>Review doctor<select value={provider.id} disabled={busy} onChange={(event) => setSelected(event.target.value)}>
      {providers.map((doctor) => <option key={doctor.id} value={doctor.id}>{doctor.displayName}</option>)}
    </select></label>
    <label>Related appointment (optional)<select name="appointment" key={provider.id} disabled={busy}>
      <option value="">Patient-level item</option>
      {appointments.filter((appointment) => appointment.providerId === provider.id).map((appointment) =>
        <option key={appointment.id} value={appointment.id}>{new Date(appointment.startsAt).toLocaleString()} ({appointment.status})</option>)}
    </select></label>
    <label>Priority<select name="priority" disabled={busy}><option value="NORMAL">Normal</option><option value="HIGH">High</option></select></label>
    <label>Review summary<input name="summary" maxLength={240} required disabled={busy} /></label>
    <label>Additional staff context (optional)<textarea name="details" maxLength={1000} rows={3} disabled={busy} /></label>
    <button className="button secondary" disabled={busy}>Flag for doctor review</button>
  </form>;
}

function PatientPanel({ patient, ownProvider, directory, isProvider, careTeam, run, busy, refresh, fail }: {
  patient: Patient; ownProvider?: Provider; directory: Provider[]; isProvider: boolean;
  careTeam: boolean;
  run: Run; busy: boolean; refresh: number; fail: Fail;
}) {
  const [data, setData] = useState<{ providers: Provider[]; booking: Provider[]; appointments: Appointment[];
    encounters: Page<Encounter>; staff: Staff[] } | null>(null);
  const [encounterPage, setEncounterPage] = useState(0);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    setData(null); setFailed(false);
    Promise.all([
      careApi.patientProviders(patient.id, controller.signal), careApi.bookingProviders(patient.id, controller.signal),
      careApi.appointments(patient.id, controller.signal), careApi.encounters(patient.id, encounterPage, controller.signal),
      isProvider ? careApi.staff(patient.id, controller.signal) : Promise.resolve<Staff[]>([]),
    ]).then(([providers, booking, appointments, encounters, staff]) => {
      if (!controller.signal.aborted) setData({ providers, booking, appointments, encounters, staff });
    }).catch((error: unknown) => { if (!controller.signal.aborted) { setFailed(true); fail(error); } });
    return () => controller.abort();
  }, [patient.id, isProvider, encounterPage, refresh, fail]);
  const owner = isProvider && ownProvider?.id === patient.ownerProviderId;
  return <section className="panel">
    <div className="panel-heading"><div><h2>{label(patient)}</h2><p>Date of birth: {patient.dateOfBirth}</p></div></div>
    {!data ? <p className="state" role="status">{failed ? 'Patient records unavailable. Refresh to retry.' : 'Loading permitted patient records...'}</p> : <>
      <div className="state"><h3>Care providers</h3>
        {data.providers.map((provider) => <p key={provider.id}>{provider.displayName}
          {provider.id === patient.ownerProviderId ? ' (owning provider)' : owner && <>{' '}
            <button className="button secondary" disabled={busy} onClick={() => {
              if (confirm(`Remove ${provider.displayName}'s access and their staff assignments?`))
                void run(() => careApi.share(patient.id, provider.id, true));
            }}>Remove provider access</button></>}</p>)}
      </div>
      {owner && <>
        {!patient.accountLinked && <form className="onboarding-form" onSubmit={(event) => void submit(event, run, async (form) => {
          const receipt = await careApi.invite(value(form, 'email'), patient.id);
          return `Invitation sent to SMTP; expires ${new Date(receipt.expiresAt).toLocaleString()}. Inbox delivery is not guaranteed.`;
        })}>
          <label>Patient invitation email<input name="email" type="email" maxLength={254} required disabled={busy} /></label>
          <button className="button secondary" disabled={busy}>Email patient invitation</button>
          <p>Each new invitation revokes older unused links. Links expire after 48 hours.</p>
        </form>}
        <form className="onboarding-form" onSubmit={(event) => void submit(event, run, async (form) => {
          await careApi.share(patient.id, value(form, 'provider'));
        })}>
          <label>Additional provider<select name="provider" required disabled={busy}>
            <option value="">Choose an approved provider</option>
            {directory.filter((provider) => !data.providers.some((linked) => linked.id === provider.id))
              .map((provider) => <option key={provider.id} value={provider.id}>{provider.displayName}</option>)}
          </select></label><button className="button secondary" disabled={busy}>Grant provider access</button>
        </form>
      </>}
      {isProvider && <div className="state"><h3>Explicit staff assignments</h3>
        {data.staff.length === 0 && <p>Invite staff before assigning them to this patient.</p>}
        {data.staff.map((staff) => <p key={staff.id}>{staff.email}: {staff.assigned ? 'Assigned' : 'Not assigned'}{' '}
          <button className="button secondary" disabled={busy} onClick={() => void run(() =>
            careApi.assign(patient.id, staff.id, staff.assigned))}>{staff.assigned ? 'Unassign staff' : 'Assign staff'}</button></p>)}
      </div>}
      <div className="state"><h3>Encounters</h3>
        {data.encounters.content.length === 0 && <p>No encounters on this page.</p>}
        {data.encounters.content.map((encounter) => <p key={encounter.id}>
          {new Date(encounter.encounterAt).toLocaleString()} - {encounter.visitType} ({encounter.status})</p>)}
      </div>
      <div className="pagination"><span>Encounter page {encounterPage + 1} of {Math.max(1, data.encounters.totalPages)}</span><div>
        <button className="button secondary" disabled={busy || encounterPage === 0} onClick={() => setEncounterPage(encounterPage - 1)}>Previous encounters</button>
        <button className="button secondary" disabled={busy || encounterPage + 1 >= data.encounters.totalPages} onClick={() => setEncounterPage(encounterPage + 1)}>Next encounters</button>
      </div></div>
      {isProvider && <form className="onboarding-form" onSubmit={(event) => void submit(event, run, async (form) => {
        await careApi.createEncounter(patient.id, iso(form, 'date'), value(form, 'type'));
      })}>
        <label>Encounter time (device timezone)<input name="date" type="datetime-local" required disabled={busy} /></label>
        <label>Visit type<input name="type" maxLength={80} required disabled={busy} /></label>
        <button className="button secondary" disabled={busy}>Record completed encounter</button>
      </form>}
      <div className="state"><h3>Appointments</h3>
        {data.appointments.length === 0 && <p>No appointments recorded.</p>}
        {data.appointments.map((appointment) => <p key={appointment.id}>
          {new Date(appointment.startsAt).toLocaleString()} - {data.providers.find((p) => p.id === appointment.providerId)?.displayName ?? 'Former care provider'}
          {' '}({appointment.status}){' '}
          {appointment.status === 'SCHEDULED' && new Date(appointment.startsAt).getTime() > Date.now()
            && data.booking.some((provider) => provider.id === appointment.providerId)
            && <button className="button secondary" disabled={busy} onClick={() => {
              if (confirm('Cancel this appointment?')) void run(() => careApi.cancel(patient.id, appointment.id));
            }}>Cancel appointment</button>}
        </p>)}
      </div>
      {careTeam && <ReviewFlagForm patient={patient} providers={data.booking} appointments={data.appointments} run={run} busy={busy} />}
      <Booking patient={patient} providers={data.booking} appointments={data.appointments}
        run={run} busy={busy} refresh={refresh} fail={fail} />
    </>}
  </section>;
}

export function CareWorkspace({ session, expired }: { session: Session; expired: () => void }) {
  const isProvider = session.roles.includes('ROLE_PROVIDER');
  const isPatient = session.roles.includes('ROLE_PATIENT');
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState('');
  const [scheduleId, setScheduleId] = useState('');
  const [focusedId, setFocusedId] = useState('');
  const [reviewed, setReviewed] = useState(false);
  const [highOnly, setHighOnly] = useState(false);
  const [refresh, setRefresh] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [data, setData] = useState<{ patients: Page<Patient>; providers: Provider[]; directory: Provider[]; staff: Staff[]; focused: Patient | null } | null>(null);
  const fail = useCallback((failure: unknown) => {
    if (failure instanceof ApiError && failure.status === 401) expired();
    else setError(failure instanceof Error ? failure.message : 'Could not complete the request.');
  }, [expired]);
  useEffect(() => {
    const controller = new AbortController();
    setData(null);
    Promise.all([careApi.patients(page, controller.signal), careApi.context(controller.signal),
      isProvider ? careApi.directory(controller.signal) : Promise.resolve<Provider[]>([]),
      isProvider ? careApi.staff(null, controller.signal) : Promise.resolve<Staff[]>([]),
      focusedId ? careApi.patient(focusedId, controller.signal) : Promise.resolve<Patient | null>(null),
    ]).then(([patients, context, directory, staff, focused]) => {
      if (!controller.signal.aborted) setData({ patients, providers: context.providers, directory, staff, focused });
    }).catch((failure: unknown) => {
      if (!controller.signal.aborted) {
        fail(failure);
        if (focusedId && failure instanceof ApiError && [403, 404].includes(failure.status)) setFocusedId('');
      }
    });
    return () => controller.abort();
  }, [page, refresh, isProvider, focusedId, fail]);
  const run: Run = async (work) => {
    setBusy(true); setError(''); setNotice('');
    try {
      const result = await work();
      setNotice(result ?? 'Saved.');
      setRefresh((current) => current + 1);
      return true;
    } catch (failure) {
      fail(failure);
      if (failure instanceof ApiError && [403, 409].includes(failure.status)) setRefresh((current) => current + 1);
      return false;
    } finally { setBusy(false); }
  };
  const patient = data?.focused ?? data?.patients.content.find((p) => p.id === selected) ?? data?.patients.content[0];
  const schedule = data?.providers.find((provider) => provider.id === scheduleId) ?? data?.providers[0];
  return <div className="care-workspace">
    {error && <p className="state error" role="alert">{error}</p>}
    {notice && <p className="state" role="status">{notice}</p>}
    <button className="button secondary" disabled={busy} onClick={() => {
      setError(''); setRefresh((current) => current + 1);
    }}>Refresh care workspace</button>
    {!data ? <p className="state" role="status">{error ? 'Workspace unavailable. Refresh to retry.' : 'Loading your care workspace...'}</p> : <>
      {!isPatient && schedule && <DoctorDashboard key={schedule.id} provider={schedule} providers={data.providers}
        chooseProvider={setScheduleId} reviewed={reviewed} chooseReviewed={setReviewed}
        highOnly={highOnly} chooseHighOnly={setHighOnly}
        onPatient={(id) => { setFocusedId(id); setNotice('Patient record selected below the dashboard.'); }}
        run={run} busy={busy} refresh={refresh} fail={fail} />}
      <section className="panel">
        <div className="panel-heading"><div><h2>{isPatient ? 'Your patient record' : 'Accessible patients'}</h2>
          <p>Access is checked on every request. Staff membership alone does not grant patient access.</p></div></div>
        <div className="state">{!patient ? <p>No accessible patients.</p> :
          <label>Patient<select value={patient.id} disabled={busy} onChange={(event) => { setFocusedId(''); setSelected(event.target.value); }}>
            {!data.patients.content.some((value) => value.id === patient.id) && <option value={patient.id}>{label(patient)} (selected record)</option>}
            {data.patients.content.map((p) => <option key={p.id} value={p.id}>{label(p)}</option>)}
          </select></label>}</div>
        <div className="pagination"><span>Page {page + 1} of {Math.max(1, data.patients.totalPages)}</span><div>
          <button className="button secondary" disabled={busy || page === 0} onClick={() => { setFocusedId(''); setPage(page - 1); }}>Previous</button>
          <button className="button secondary" disabled={busy || page + 1 >= data.patients.totalPages} onClick={() => { setFocusedId(''); setPage(page + 1); }}>Next</button>
        </div></div>
        {isProvider && <form className="onboarding-form" onSubmit={(event) => void submit(event, run, async (form) => {
          await careApi.createPatient(value(form, 'given'), value(form, 'family'), value(form, 'dob'));
          setPage(0); setSelected(''); setFocusedId('');
        })}>
          <h3>Create a patient owned by your provider account</h3>
          <label>Given name<input name="given" maxLength={100} required disabled={busy} /></label>
          <label>Family name<input name="family" maxLength={100} required disabled={busy} /></label>
          <label>Date of birth<input name="dob" type="date" required disabled={busy} /></label>
          <button className="button secondary" disabled={busy}>Create patient</button>
        </form>}
      </section>
      {patient && <PatientPanel key={patient.id} patient={patient} ownProvider={isProvider ? data.providers[0] : undefined}
        directory={data.directory} isProvider={isProvider} careTeam={!isPatient} run={run} busy={busy} refresh={refresh} fail={fail} />}
      {isProvider && <section className="panel">
        <div className="panel-heading"><div><h2>Your staff</h2><p>Membership permits schedule management. Patient access requires explicit assignment above.</p></div></div>
        <form className="onboarding-form" onSubmit={(event) => void submit(event, run, async (form) => {
          const receipt = await careApi.invite(value(form, 'email'));
          return `Staff invitation sent to SMTP; expires ${new Date(receipt.expiresAt).toLocaleString()}.`;
        })}>
          <label>Staff invitation email<input name="email" type="email" maxLength={254} required disabled={busy} /></label>
          <button className="button secondary" disabled={busy}>Email staff invitation</button>
        </form>
        <div className="state">{data.staff.length === 0 && <p>No staff have accepted an invitation yet.</p>}
          {data.staff.map((staff) => <p key={staff.id}>{staff.email}{' '}
            <button className="button secondary" disabled={busy} onClick={() => {
              if (confirm(`Revoke ${staff.email}'s membership and all assignments for your provider?`))
                void run(() => careApi.revokeStaff(staff.id));
            }}>Revoke staff access</button></p>)}
        </div>
      </section>}
      {!isPatient && <section>
        {schedule ? <Schedule key={schedule.id} provider={schedule} run={run} busy={busy} refresh={refresh} fail={fail} />
          : <p className="state">No active provider membership permits schedule management.</p>}
      </section>}
    </>}
  </div>;
}
