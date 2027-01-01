import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';
import { ADMIN, BASE, PASSWORD, Session, addisDate, email, emailToken, invitationToken, latestEmail, status, totp, RUN } from './helpers';

// One QA session across every role, in order. Later steps use what earlier steps created.

interface Provider { id: string; displayName: string }
interface Patient { id: string; givenName: string; familyName: string; nationalId: string | null; phoneNumber: string | null }
interface Slot { startsAt: string; endsAt: string }
interface Appointment { id: string; status: string; startsAt: string; providerId: string; patientId: string }
interface Application { id: string; email: string; status: string }

const DR_A = { email: email('dr.a'), name: `Dr. Abeba QA ${RUN} · QA Family Clinic` };
const DR_B = { email: email('dr.b'), name: `Dr. Bekele QA ${RUN} · QA Heart Center` };
const DR_DENIED = { email: email('dr.denied'), name: `Dr. Denied QA ${RUN}` };
const DR_UI = { email: email('dr.ui'), name: `Dr. Interface QA ${RUN}` };
const DR_LOCK = { email: email('dr.lock'), name: `Dr. Lockout QA ${RUN}` };
const NEW_PASSWORD = 'qa-synthetic-new-password-2';
const FAMILY_EMAIL = email('family');
const CAREGIVER_EMAIL = email('caregiver');
const PATIENT_EMAIL = email('patient');
const STAFF_EMAIL = email('staff');
const STAFF_UI_EMAIL = email('staff.ui');
const STAFF_SWITCH_EMAIL = email('staff.switch');
const SEED = parseInt(RUN, 36);
const FAYDA = (SEED % 1e12).toString().padStart(12, '7');
const PHONE_LOCAL = `09${(SEED % 1e8).toString().padStart(8, '3')}`;
const PHONE_E164 = `+2519${PHONE_LOCAL.slice(2)}`;
const DAY = addisDate(4);

const s: {
  admin?: Session; a?: Session; b?: Session; staff?: Session; patient?: Session;
  providerA?: Provider; providerB?: Provider; p1?: Patient; p2?: Patient; p3?: Patient; staffId?: string;
  appointment?: Appointment; facilityId?: string;
} = {};
const need = <T,>(value: T | undefined, what: string): T => { if (value === undefined) throw new Error(`Earlier step did not produce ${what}`); return value; };

test.describe('QA: API and permissions', () => {
  test.afterAll(async () => { for (const session of [s.admin, s.a, s.b, s.staff, s.patient]) await session?.dispose(); });

  // ------------------------------------------------------------------ Authentication
  test('A1 sign-in rejects a wrong password', async () => {
    const anon = await Session.anonymous();
    expect(await status(anon.loginRaw(ADMIN.email, 'not-the-password-at-all'))).toBe(401);
    await anon.dispose();
  });

  test('A2 the bootstrap administrator signs in', async () => {
    s.admin = await Session.login(ADMIN.email, ADMIN.password);
    const me = await s.admin.json<{ email: string; roles: string[] }>(s.admin.get('/api/v1/auth/me'));
    expect(me.roles).toContain('ROLE_PLATFORM_ADMIN');
  });

  test('A2b signing in replaces the session cookie (session fixation) and /auth/me lists roles only', async () => {
    const anon = await Session.anonymous();
    const cookie = async () => (await anon.ctx.storageState()).cookies.find((c) => c.name === 'JSESSIONID')?.value;
    const headers = await anon.csrf();
    const before = await cookie();
    expect(before, 'the CSRF request starts a session').toBeTruthy();
    expect((await anon.ctx.post('/api/v1/auth/login', { form: { email: ADMIN.email, password: ADMIN.password }, headers })).status()).toBe(204);
    const after = await cookie();
    expect(after).toBeTruthy();
    expect(after, 'a new session id after sign-in').not.toBe(before);
    const me = await anon.json<{ roles: string[] }>(anon.get('/api/v1/auth/me'));
    expect(me.roles).toEqual(['ROLE_PLATFORM_ADMIN']);
    await anon.dispose();
  });

  test('A3 state-changing requests without a CSRF token are refused', async () => {
    const admin = need(s.admin, 'admin');
    expect(await status(admin.send('POST', '/api/v1/admin/facilities', { name: 'x' }, false))).toBe(403);
  });

  test('A4 anonymous users cannot read patient data', async () => {
    const anon = await Session.anonymous();
    expect(await status(anon.get('/api/v1/patients'))).toBe(401);
    expect(await status(anon.get('/api/v1/auth/me'))).toBe(401);
    await anon.dispose();
  });

  // ------------------------------------------------------------------ Doctor onboarding
  test('B1 doctors apply, and cannot sign in before approval', async () => {
    const anon = await Session.anonymous();
    for (const dr of [DR_A, DR_B, DR_DENIED]) {
      await anon.json(anon.post('/api/v1/onboarding/provider-applications', { email: dr.email, password: PASSWORD, displayName: dr.name }), 201);
    }
    expect(await status(anon.post('/api/v1/onboarding/provider-applications', { email: DR_A.email, password: PASSWORD, displayName: 'Again' }))).toBe(409);
    expect(await status(anon.post('/api/v1/onboarding/provider-applications', { email: email('short'), password: 'short', displayName: 'X' }))).toBe(400);
    expect(await status(anon.loginRaw(DR_A.email, PASSWORD))).toBe(401);
    await anon.dispose();
  });

  test('B2 the administrator approves two doctors and denies one with a reason', async () => {
    const admin = need(s.admin, 'admin');
    const page = await admin.json<{ content: Application[] }>(admin.get('/api/v1/onboarding/provider-applications?status=PENDING&size=100'));
    const find = (mail: string) => need(page.content.find((a) => a.email === mail), `application ${mail}`);
    await admin.json(admin.post(`/api/v1/onboarding/provider-applications/${find(DR_A.email).id}/approve`));
    await admin.json(admin.post(`/api/v1/onboarding/provider-applications/${find(DR_B.email).id}/approve`));
    expect(await status(admin.post(`/api/v1/onboarding/provider-applications/${find(DR_DENIED.email).id}/deny`, { reason: '' }))).toBe(400);
    await admin.json(admin.post(`/api/v1/onboarding/provider-applications/${find(DR_DENIED.email).id}/deny`, { reason: 'License could not be verified' }));
    expect(await status(admin.post(`/api/v1/onboarding/provider-applications/${find(DR_A.email).id}/approve`))).toBe(409);
  });

  test('B3 approved doctors sign in; denied ones cannot; doctors cannot review applications', async () => {
    s.a = await Session.login(DR_A.email);
    s.b = await Session.login(DR_B.email);
    s.providerA = await s.a.json<Provider>(s.a.get('/api/v1/onboarding/provider'));
    s.providerB = await s.b.json<Provider>(s.b.get('/api/v1/onboarding/provider'));
    expect(s.providerA.displayName).toBe(DR_A.name);
    const anon = await Session.anonymous();
    expect(await status(anon.loginRaw(DR_DENIED.email, PASSWORD))).toBe(401);
    await anon.dispose();
    expect(await status(s.a.get('/api/v1/onboarding/provider-applications?status=PENDING'))).toBe(403);
  });

  // ------------------------------------------------------------------ Facilities
  test('C1 administrators manage facilities; everyone signed in can search them', async () => {
    const admin = need(s.admin, 'admin'), a = need(s.a, 'doctor A');
    const facility = await admin.json<{ id: string }>(admin.post('/api/v1/admin/facilities', {
      name: `QA Family Clinic ${RUN}`, type: 'CLINIC', ownership: 'PRIVATE', region: 'Addis Ababa', city: 'Addis Ababa',
      subCity: 'Bole', phone: '+251 11 000 0000', licenseNumber: `LIC-${RUN}` }), 201);
    s.facilityId = facility.id;
    expect(await status(admin.post('/api/v1/admin/facilities', { name: 'Dup', type: 'CLINIC', ownership: 'PRIVATE',
      region: 'Addis Ababa', city: 'Addis Ababa', licenseNumber: `lic-${RUN}` }))).toBe(409);
    expect(await status(a.post('/api/v1/admin/facilities', { name: 'Nope', type: 'CLINIC', ownership: 'PRIVATE', region: 'R', city: 'C' }))).toBe(403);
    expect(await status(admin.put(`/api/v1/admin/facilities/${facility.id}/providers/${need(s.providerA, 'provider A').id}`))).toBe(204);
    const found = await a.json<{ content: { id: string }[] }>(a.get(`/api/v1/facilities?q=${encodeURIComponent(`family clinic ${RUN}`)}`));
    expect(found.content.map((f) => f.id)).toContain(facility.id);
    const detail = await a.json<{ providers: Provider[] }>(a.get(`/api/v1/facilities/${facility.id}`));
    expect(detail.providers.map((p) => p.id)).toContain(s.providerA!.id);
  });

  // ------------------------------------------------------------------ Schedule
  test('D1 doctors set weekly hours, which produce 30-minute slots', async () => {
    const a = need(s.a, 'doctor A'), id = need(s.providerA, 'provider A').id;
    const windows = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']
      .map((dayOfWeek) => ({ dayOfWeek, startTime: '08:00', endTime: '17:00' }));
    await a.json(a.put(`/api/v1/providers/${id}/availability`, { windows }));
    expect((await a.json<unknown[]>(a.get(`/api/v1/providers/${id}/availability`))).length).toBe(7);
    expect(await status(a.put(`/api/v1/providers/${id}/availability`, { windows: [{ dayOfWeek: 'MONDAY', startTime: '12:00', endTime: '09:00' }] }))).toBe(400);
    const slots = await a.json<Slot[]>(a.get(`/api/v1/providers/${id}/available-slots?date=${DAY}`));
    expect(slots.length).toBe(18);
    for (const slot of slots) expect(Date.parse(slot.endsAt) - Date.parse(slot.startsAt)).toBe(30 * 60_000);
    expect(new Intl.DateTimeFormat('en-GB', { timeZone: 'Africa/Addis_Ababa', hour: '2-digit', minute: '2-digit' }).format(new Date(slots[0]!.startsAt))).toBe('08:00');
  });

  test('D2 time off removes slots; other doctors cannot change someone else\'s hours', async () => {
    const a = need(s.a, 'doctor A'), b = need(s.b, 'doctor B'), id = need(s.providerA, 'provider A').id;
    const before = await a.json<Slot[]>(a.get(`/api/v1/providers/${id}/available-slots?date=${DAY}`));
    await a.json(a.post(`/api/v1/providers/${id}/time-off`, { startsAt: before[0]!.startsAt, endsAt: before[1]!.endsAt }), 204);
    const after = await a.json<Slot[]>(a.get(`/api/v1/providers/${id}/available-slots?date=${DAY}`));
    expect(after.length).toBe(before.length - 2);
    expect(after.map((x) => x.startsAt)).not.toContain(before[0]!.startsAt);
    expect(await status(b.put(`/api/v1/providers/${id}/availability`, { windows: [] }))).toBe(403);
    expect(await status(b.post(`/api/v1/providers/${id}/time-off`, { startsAt: before[5]!.startsAt, endsAt: before[5]!.endsAt }))).toBe(403);
  });

  // ------------------------------------------------------------------ Patients and identity
  test('E1 registering a patient normalizes the Fayda ID and phone', async () => {
    const a = need(s.a, 'doctor A');
    s.p1 = await a.json<Patient>(a.post('/api/v1/patients', { givenName: 'Abebe', familyName: `QA${RUN}`, dateOfBirth: '1984-03-12',
      nationalId: `${FAYDA.slice(0, 4)} ${FAYDA.slice(4, 8)} ${FAYDA.slice(8)}`, phoneNumber: PHONE_LOCAL }), 201);
    expect(s.p1.nationalId).toBe(FAYDA);
    expect(s.p1.phoneNumber).toBe(PHONE_E164);
    expect(await status(a.post('/api/v1/patients', { givenName: 'Bad', familyName: 'Id', dateOfBirth: '1990-01-01', nationalId: '12345' }))).toBe(400);
    expect(await status(a.post('/api/v1/patients', { givenName: 'Bad', familyName: 'Phone', dateOfBirth: '1990-01-01', phoneNumber: '0111234567' }))).toBe(400);
    expect(await status(a.post('/api/v1/patients', { givenName: 'Future', familyName: 'Birth', dateOfBirth: addisDate(30) }))).toBe(400);
  });

  test('E2 another clinic cannot register the same Fayda ID, and is warned about a likely duplicate', async () => {
    const b = need(s.b, 'doctor B');
    const taken = await b.post('/api/v1/patients', { givenName: 'Abebe', familyName: 'Again', dateOfBirth: '1984-03-12', nationalId: FAYDA });
    expect(taken.status()).toBe(409);
    const body = await taken.json() as Record<string, unknown>;
    expect(body.code).toBe('patient-exists');
    expect(JSON.stringify(body)).not.toContain(need(s.p1, 'patient 1').id);
    const maybe = await b.post('/api/v1/patients', { givenName: 'Abebe', familyName: 'Other', dateOfBirth: '1984-03-12', phoneNumber: PHONE_E164 });
    expect(maybe.status()).toBe(409);
    expect((await maybe.json() as Record<string, unknown>).code).toBe('possible-duplicate');
    s.p2 = await b.json<Patient>(b.post('/api/v1/patients', { givenName: 'Abebe', familyName: 'Other', dateOfBirth: '1984-03-12',
      phoneNumber: PHONE_E164, acknowledgePossibleDuplicate: true }), 201);
  });

  test('E3 each clinic sees only its own patients', async () => {
    const a = need(s.a, 'doctor A'), b = need(s.b, 'doctor B'), p1 = need(s.p1, 'patient 1'), p2 = need(s.p2, 'patient 2');
    const listA = await a.json<{ content: Patient[] }>(a.get('/api/v1/patients?size=100'));
    expect(listA.content.map((p) => p.id)).toContain(p1.id);
    expect(listA.content.map((p) => p.id)).not.toContain(p2.id);
    expect(await status(b.get(`/api/v1/patients/${p1.id}`))).toBe(403);
    expect(await status(a.get(`/api/v1/patients/${p2.id}`))).toBe(403);
    expect(await status(a.get('/api/v1/patients/00000000-0000-0000-0000-000000000000'))).toBeGreaterThanOrEqual(403);
  });

  // ------------------------------------------------------------------ Sharing
  test('F1 the primary doctor shares and unshares a record; only the primary doctor can share', async () => {
    const a = need(s.a, 'doctor A'), b = need(s.b, 'doctor B'), p1 = need(s.p1, 'patient 1'), pb = need(s.providerB, 'provider B');
    expect(await status(a.put(`/api/v1/access/patients/${p1.id}/providers/${pb.id}`))).toBe(204);
    await b.json(b.get(`/api/v1/patients/${p1.id}`));
    const team = await a.json<Provider[]>(a.get(`/api/v1/access/patients/${p1.id}/providers`));
    expect(team.map((p) => p.id)).toEqual(expect.arrayContaining([need(s.providerA, 'provider A').id, pb.id]));
    expect(await status(b.put(`/api/v1/access/patients/${p1.id}/providers/${pb.id}`))).toBe(403);
    expect(await status(a.delete(`/api/v1/access/patients/${p1.id}/providers/${pb.id}`))).toBe(204);
    expect(await status(b.get(`/api/v1/patients/${p1.id}`))).toBe(403);
  });

  // ------------------------------------------------------------------ Staff
  test('G1 staff are invited by email and accept the link', async () => {
    const a = need(s.a, 'doctor A');
    await a.json(a.post('/api/v1/invitations/staff', { email: STAFF_EMAIL }), 201);
    const token = await invitationToken(STAFF_EMAIL);
    const anon = await Session.anonymous();
    expect(await status(anon.post('/api/v1/invitations/accept', { token, email: email('someone.else'), password: PASSWORD }))).toBe(400);
    expect(await status(anon.post('/api/v1/invitations/accept', { token, email: STAFF_EMAIL, password: PASSWORD }))).toBe(204);
    expect(await status(anon.post('/api/v1/invitations/accept', { token, email: STAFF_EMAIL, password: PASSWORD }))).toBe(400);
    await anon.dispose();
    s.staff = await Session.login(STAFF_EMAIL);
    const staffList = await a.json<{ id: string; email: string }[]>(a.get('/api/v1/access/staff'));
    s.staffId = need(staffList.find((x) => x.email === STAFF_EMAIL), 'staff in list').id;
  });

  test('G2 staff see a patient only after assignment, and cannot record visits', async () => {
    const a = need(s.a, 'doctor A'), staff = need(s.staff, 'staff'), p1 = need(s.p1, 'patient 1'), staffId = need(s.staffId, 'staff id');
    expect(await status(staff.get(`/api/v1/patients/${p1.id}`))).toBe(403);
    expect(await status(a.put(`/api/v1/access/patients/${p1.id}/staff/${staffId}`))).toBe(204);
    await staff.json(staff.get(`/api/v1/patients/${p1.id}`));
    const visit = { encounterAt: new Date().toISOString(), visitType: 'Staff attempt', status: 'COMPLETED' };
    expect(await status(staff.post(`/api/v1/patients/${p1.id}/encounters`, visit))).toBe(403);
    expect(await status(staff.post(`/api/v1/patients/${p1.id}/allergies`, { substance: 'Dust', severity: 'MILD' }))).toBe(403);
    // Staff may manage their doctor's schedule.
    const id = need(s.providerA, 'provider A').id;
    const windows = await staff.json<{ dayOfWeek: string; startTime: string; endTime: string }[]>(staff.get(`/api/v1/providers/${id}/availability`));
    await staff.json(staff.put(`/api/v1/providers/${id}/availability`, { windows }));
  });

  // ------------------------------------------------------------------ Patient portal account
  test('H1 the patient is invited, accepts, and sees only their own record', async () => {
    const a = need(s.a, 'doctor A'), b = need(s.b, 'doctor B'), p1 = need(s.p1, 'patient 1'), p2 = need(s.p2, 'patient 2');
    expect(await status(b.post(`/api/v1/invitations/patients/${p1.id}`, { email: PATIENT_EMAIL }))).toBe(403);
    await a.json(a.post(`/api/v1/invitations/patients/${p1.id}`, { email: PATIENT_EMAIL }), 201);
    const token = await invitationToken(PATIENT_EMAIL);
    const anon = await Session.anonymous();
    expect(await status(anon.post('/api/v1/invitations/accept', { token, email: PATIENT_EMAIL, password: PASSWORD }))).toBe(204);
    await anon.dispose();
    s.patient = await Session.login(PATIENT_EMAIL);
    const mine = await s.patient.json<{ content: Patient[] }>(s.patient.get('/api/v1/patients'));
    expect(mine.content.map((p) => p.id)).toEqual([p1.id]);
    expect(await status(s.patient.get(`/api/v1/patients/${p2.id}`))).toBe(403);
    expect(await status(a.post(`/api/v1/invitations/patients/${p1.id}`, { email: email('second') }))).toBe(409);
  });

  test('H2 the patient updates their own phone; other doctors cannot', async () => {
    const patient = need(s.patient, 'patient'), b = need(s.b, 'doctor B'), p1 = need(s.p1, 'patient 1');
    const updated = await patient.json<Patient>(patient.put(`/api/v1/patients/${p1.id}/identifiers`, { nationalId: FAYDA, phoneNumber: '0711000111' }));
    expect(updated.phoneNumber).toBe('+251711000111');
    expect(updated.nationalId).toBe(FAYDA);
    expect(await status(b.put(`/api/v1/patients/${p1.id}/identifiers`, { nationalId: FAYDA }))).toBe(403);
  });

  // ------------------------------------------------------------------ Appointments
  test('I1 the patient books an open slot; the same slot cannot be booked twice', async () => {
    const a = need(s.a, 'doctor A'), patient = need(s.patient, 'patient'), p1 = need(s.p1, 'patient 1'), pa = need(s.providerA, 'provider A');
    const slots = await patient.json<Slot[]>(patient.get(`/api/v1/providers/${pa.id}/available-slots?date=${DAY}`));
    s.appointment = await patient.json<Appointment>(patient.post(`/api/v1/patients/${p1.id}/appointments`, { providerId: pa.id, startsAt: slots[0]!.startsAt }), 201);
    expect(s.appointment.status).toBe('SCHEDULED');
    s.p3 = await a.json<Patient>(a.post('/api/v1/patients', { givenName: 'Almaz', familyName: `QA${RUN}`, dateOfBirth: '1991-07-25' }), 201);
    expect(await status(a.post(`/api/v1/patients/${s.p3.id}/appointments`, { providerId: pa.id, startsAt: slots[0]!.startsAt }))).toBe(409);
    const left = await patient.json<Slot[]>(patient.get(`/api/v1/providers/${pa.id}/available-slots?date=${DAY}`));
    expect(left.map((x) => x.startsAt)).not.toContain(slots[0]!.startsAt);
  });

  test('I2 bookings outside open hours or with doctors off the care team are refused', async () => {
    const patient = need(s.patient, 'patient'), p1 = need(s.p1, 'patient 1');
    const night = new Date(`${DAY}T22:00:00+03:00`).toISOString();
    expect(await status(patient.post(`/api/v1/patients/${p1.id}/appointments`, { providerId: need(s.providerA, 'A').id, startsAt: night }))).toBeGreaterThanOrEqual(400);
    expect(await status(patient.post(`/api/v1/patients/${p1.id}/appointments`, { providerId: need(s.providerB, 'B').id, startsAt: night }))).toBe(403);
  });

  test('I3 rescheduling frees the old time; cancelling works; the doctor sees the schedule', async () => {
    const patient = need(s.patient, 'patient'), a = need(s.a, 'doctor A'), p1 = need(s.p1, 'patient 1'), pa = need(s.providerA, 'A');
    const appt = need(s.appointment, 'appointment');
    const slots = await patient.json<Slot[]>(patient.get(`/api/v1/providers/${pa.id}/available-slots?date=${DAY}`));
    const moved = await patient.json<Appointment>(patient.post(`/api/v1/patients/${p1.id}/appointments/${appt.id}/reschedule`, { startsAt: slots[2]!.startsAt }));
    expect(moved.startsAt).toBe(slots[2]!.startsAt);
    const free = await patient.json<Slot[]>(patient.get(`/api/v1/providers/${pa.id}/available-slots?date=${DAY}`));
    expect(free.map((x) => x.startsAt)).toContain(appt.startsAt);
    const schedule = await a.json<Appointment[]>(a.get(`/api/v1/providers/${pa.id}/appointments`));
    expect(schedule.map((x) => x.id)).toContain(appt.id);
    const cancelled = await patient.json<Appointment>(patient.post(`/api/v1/patients/${p1.id}/appointments/${appt.id}/cancel`));
    expect(cancelled.status).toBe('CANCELLED');
    // Book again for the UI checks later.
    s.appointment = await patient.json<Appointment>(patient.post(`/api/v1/patients/${p1.id}/appointments`, { providerId: pa.id, startsAt: slots[4]!.startsAt }), 201);
  });

  // ------------------------------------------------------------------ Visits and clinical record
  test('J1 doctors record visits and health record entries that the patient can see', async () => {
    const a = need(s.a, 'doctor A'), patient = need(s.patient, 'patient'), p1 = need(s.p1, 'patient 1');
    await a.json(a.post(`/api/v1/patients/${p1.id}/encounters`, { encounterAt: new Date(Date.now() - 86_400_000).toISOString(),
      visitType: 'Blood pressure follow-up', status: 'COMPLETED' }), 201);
    await a.json(a.post(`/api/v1/patients/${p1.id}/allergies`, { substance: 'Penicillin', reaction: 'Hives', severity: 'SEVERE' }), 201);
    await a.json(a.post(`/api/v1/patients/${p1.id}/conditions`, { name: 'High blood pressure', icd10Code: 'i10', onsetDate: '2025-03-14' }), 201);
    await a.json(a.post(`/api/v1/patients/${p1.id}/medications`, { name: 'Amlodipine', dose: '5 mg tablet',
      instructions: '1 tablet every morning', startedOn: '2025-03-14', refills: 2 }), 201);
    const visits = await patient.json<{ content: { visitType: string }[] }>(patient.get(`/api/v1/patients/${p1.id}/encounters`));
    expect(visits.content.map((v) => v.visitType)).toContain('Blood pressure follow-up');
    expect((await patient.json<{ substance: string }[]>(patient.get(`/api/v1/patients/${p1.id}/allergies`))).map((x) => x.substance)).toContain('Penicillin');
    expect((await patient.json<{ icd10Code: string }[]>(patient.get(`/api/v1/patients/${p1.id}/conditions`)))[0]!.icd10Code).toBe('I10');
  });

  test('J2 the patient requests a refill once; the doctor sees it', async () => {
    const a = need(s.a, 'doctor A'), patient = need(s.patient, 'patient'), p1 = need(s.p1, 'patient 1');
    const meds = await patient.json<{ id: string; refillPending: boolean }[]>(patient.get(`/api/v1/patients/${p1.id}/medications`));
    await patient.json(patient.post(`/api/v1/patients/${p1.id}/medications/${meds[0]!.id}/refill-requests`), 201);
    expect(await status(patient.post(`/api/v1/patients/${p1.id}/medications/${meds[0]!.id}/refill-requests`))).toBe(409);
    expect(await status(a.post(`/api/v1/patients/${p1.id}/medications/${meds[0]!.id}/refill-requests`))).toBe(403);
    const refills = await a.json<{ medicationName: string }[]>(a.get(`/api/v1/patients/${p1.id}/refill-requests`));
    expect(refills.map((r) => r.medicationName)).toContain('Amlodipine');
  });

  test('J3 the doctor approves the refill from the In Basket; the patient sees who approved it', async () => {
    const patient = need(s.patient, 'patient'), a = need(s.a, 'doctor A'), p1 = need(s.p1, 'patient 1');
    const inbox = await a.json<{ id: string; patientId: string; medicationName: string; refillsLeft: number }[]>(a.get('/api/v1/inbox/refill-requests'));
    const refill = need(inbox.find((r) => r.patientId === p1.id && r.medicationName === 'Amlodipine'), 'refill in inbox');
    expect(await status(patient.get('/api/v1/inbox/refill-requests'))).toBe(403);
    expect(await status(need(s.staff, 'staff').get('/api/v1/inbox/refill-requests'))).toBe(403);
    const decide = `/api/v1/patients/${p1.id}/refill-requests/${refill.id}/decision`;
    expect(await status(patient.put(decide, { decision: 'APPROVED' }))).toBe(403);
    expect(await status(a.put(decide, { decision: 'DENIED' }))).toBe(400);
    const approved = await a.json<{ status: string; decidedBy: string; refillsLeft: number }>(a.put(decide, { decision: 'APPROVED' }));
    expect(approved.status).toBe('APPROVED');
    expect(approved.refillsLeft).toBe(refill.refillsLeft - 1);
    expect(await status(a.put(decide, { decision: 'APPROVED' }))).toBe(409);
    const mine = await patient.json<{ id: string; status: string; decidedBy: string }[]>(patient.get(`/api/v1/patients/${p1.id}/refill-requests`));
    expect(mine.find((r) => r.id === refill.id)?.decidedBy).toBe(DR_A.name);
  });

  test('J4 the patient and doctor exchange secure messages; email alerts carry no health details', async () => {
    const patient = need(s.patient, 'patient'), a = need(s.a, 'doctor A'), providerA = need(s.providerA, 'provider A');
    const subject = `Ankle still swollen ${RUN}`;
    const before = Date.now() - 1000;
    const thread = await patient.json<{ id: string }>(patient.post('/api/v1/messages/threads',
      { providerId: providerA.id, subject, body: 'Is this normal a week after the sprain?' }), 201);
    const listed = await a.json<{ id: string; unread: boolean }[]>(a.get('/api/v1/messages/threads'));
    expect(listed.find((t) => t.id === thread.id)?.unread).toBe(true);
    const alert = await latestEmail(DR_A.email, before);
    expect(alert).toContain('A patient sent you a message');
    expect(alert).not.toContain('Ankle');
    for (const outsider of [need(s.staff, 'staff'), need(s.admin, 'admin')]) {
      expect(await status(outsider.get(`/api/v1/messages/threads/${thread.id}`))).toBe(403);
    }
    expect(await status(patient.post(`/api/v1/messages/threads/${thread.id}/messages`, { body: ' ' }))).toBe(400);
  });

  test('J5 a lab result stays hidden from the patient until the doctor releases it with a note', async () => {
    const patient = need(s.patient, 'patient'), a = need(s.a, 'doctor A'), p1 = need(s.p1, 'patient 1');
    const base = `/api/v1/patients/${p1.id}/results`;
    const recorded = await a.json<{ id: string; released: boolean; components: { flag: string | null }[] }>(a.post(base, {
      name: 'Lipid panel', collectedAt: new Date(Date.now() - 86_400_000).toISOString(), status: 'FINAL', release: false,
      components: [
        { name: 'Total cholesterol', value: '212', unit: 'mg/dL', low: null, high: 200, abnormal: false },
        { name: 'HDL cholesterol', value: '52', unit: 'mg/dL', low: 40, high: null, abnormal: false },
      ] }), 201);
    expect(recorded.components.map((c) => c.flag)).toEqual(['H', null]);
    expect((await patient.json<unknown[]>(patient.get(base))).length).toBe(0);
    expect(await status(patient.get(`${base}/${recorded.id}`))).toBe(404);
    expect(await status(patient.post(base, { name: 'Fake', collectedAt: new Date().toISOString(), status: 'FINAL', release: true,
      components: [{ name: 'X', value: '1', unit: '', low: null, high: null, abnormal: false }] }))).toBe(403);
    expect(await status(need(s.admin, 'admin').get(base))).toBe(403);

    const before = Date.now() - 1000;
    await a.json(a.put(`${base}/${recorded.id}/release`, { note: 'Your cholesterol is slightly high. We will talk about diet at your next visit.' }));
    const alert = await latestEmail(PATIENT_EMAIL, before);
    expect(alert).toContain('#results');
    expect(alert).not.toContain('cholesterol');
    const seen = await patient.json<{ id: string; isNew: boolean; note: string }[]>(patient.get(base));
    expect(seen[0]).toMatchObject({ id: recorded.id, isNew: true });
    expect(seen[0]!.note).toContain('slightly high');
  });

  test('J6 the clinic bills the patient; a confirmed payment marks it paid with a receipt; unpaid bills can be voided', async () => {
    const patient = need(s.patient, 'patient'), a = need(s.a, 'doctor A'), p1 = need(s.p1, 'patient 1');
    const base = `/api/v1/patients/${p1.id}/bills`;
    const today = addisDate(0);
    const newBill = (description: string, amountEtb: string) => a.json<{ id: string; status: string }>(a.post(base,
      { description, serviceDate: today, dueDate: addisDate(30), amountEtb }), 201);
    expect(await status(patient.post(base, { description: 'x', serviceDate: today, dueDate: today, amountEtb: '1' }))).toBe(403);
    expect(await status(a.post(base, { description: 'x', serviceDate: today, dueDate: today, amountEtb: '0' }))).toBe(400);

    const visit = await newBill('Office visit', '600');
    expect(await status(a.post(`${base}/${visit.id}/payments`, {}))).toBe(403);
    const started = await patient.json<{ txRef: string; sandbox: boolean }>(patient.post(`${base}/${visit.id}/payments`, { method: 'TELEBIRR' }), 201);
    expect(started.sandbox).toBe(true);
    // Only the payment provider's answer counts: a forged webhook is refused.
    const anon = await Session.anonymous();
    expect(await status(anon.post('/api/v1/payments/webhook', { tx_ref: started.txRef, status: 'success' }))).toBe(401);
    await anon.dispose();
    const before = Date.now() - 1000;
    const paid = await patient.json<{ status: string; bill: { status: string; receipt: string } }>(
      patient.post(`/api/v1/payments/sandbox/${started.txRef}`, { success: true }));
    expect(paid.status).toBe('SUCCEEDED');
    expect(paid.bill.receipt).toMatch(/^MC-\d{4}-\d{6}$/);
    expect(await latestEmail(PATIENT_EMAIL, before)).toContain(paid.bill.receipt);
    expect(await status(patient.post(`${base}/${visit.id}/payments`, {}))).toBe(409);

    const duplicate = await newBill('Office visit (duplicate)', '600');
    expect(await status(a.put(`${base}/${duplicate.id}/void`, { reason: 'Entered twice' }))).toBe(200);
    expect(await status(a.put(`${base}/${visit.id}/void`, { reason: 'Too late' }))).toBe(409);
    await newBill('Lipid panel', '1450.50');
  });

  test('J7 only the patient turns on text alerts; texts carry no health details', async () => {
    const patient = need(s.patient, 'patient'), a = need(s.a, 'doctor A'), p1 = need(s.p1, 'patient 1');
    const base = `/api/v1/patients/${p1.id}`;
    expect(await status(a.put(`${base}/sms-preference`, { optIn: true }))).toBe(403);
    const updated = await patient.json<{ smsOptIn: boolean }>(patient.put(`${base}/sms-preference`, { optIn: true }));
    expect(updated.smsOptIn).toBe(true);
    // A doctor's message to the patient now also queues a short text alert.
    const thread = await a.json<{ id: string }>(a.post('/api/v1/messages/threads',
      { patientId: p1.id, subject: `Blood pressure plan ${RUN}`, body: 'Please cut down on salt.' }), 201);
    expect(thread.id).toBeTruthy();
    const texts = await patient.json<{ body: string }[]>(patient.get(`${base}/texts`));
    expect(texts.length).toBeGreaterThanOrEqual(2);
    for (const text of texts) {
      expect(text.body).toMatch(/^MyChart Ethiopia: /);
      expect(text.body).not.toMatch(/salt|blood pressure/i);
    }
    expect(await status(need(s.b, 'doctor B').get(`${base}/texts`))).toBe(403);
    await patient.json(patient.put(`${base}/sms-preference`, { optIn: false }));
  });

  test('J8 the patient gives a family member access; the proxy acts for them and the patient can end it', async () => {
    const patient = need(s.patient, 'patient'), p1 = need(s.p1, 'patient 1');
    const base = `/api/v1/patients/${p1.id}`;
    const before = Date.now() - 1000;
    const invited = await patient.json<{ id: string; state: string }>(patient.post(`${base}/proxies`, { email: FAMILY_EMAIL, relationship: 'CHILD' }), 201);
    expect(invited.state).toBe('PENDING');
    const token = await emailToken(FAMILY_EMAIL, 'proxy', before);
    const anon = await Session.anonymous();
    expect(await status(anon.post('/api/v1/proxies/accept', { token, email: email('wrong'), password: PASSWORD }))).toBe(400);
    expect(await status(anon.post('/api/v1/proxies/accept', { token, email: FAMILY_EMAIL, password: PASSWORD }))).toBe(204);
    await anon.dispose();

    const family = await Session.login(FAMILY_EMAIL);
    const visible = await family.json<{ content: { id: string }[] }>(family.get('/api/v1/patients'));
    expect(visible.content.map((p) => p.id)).toEqual([p1.id]);
    expect((await family.json<unknown[]>(family.get(`${base}/medications`))).length).toBeGreaterThan(0);
    expect(await status(family.post(`${base}/proxies`, { email: email('third'), relationship: 'OTHER' }))).toBe(403);
    const log = await patient.json<{ content: { actorEmail: string }[] }>(patient.get(`${base}/access-log?size=100`));
    expect(log.content.some((e) => e.actorEmail === FAMILY_EMAIL)).toBe(true);

    await patient.json(patient.delete(`${base}/proxies/${invited.id}`));
    expect(await status(family.get(base))).toBe(403);
    await family.dispose();
  });

  test('J9 patients choose the language of their texts', async () => {
    const patient = need(s.patient, 'patient'), p1 = need(s.p1, 'patient 1');
    expect(await status(patient.put(`/api/v1/patients/${p1.id}/language`, { language: 'fr' }))).toBe(400);
    expect(await status(need(s.a, 'doctor A').put(`/api/v1/patients/${p1.id}/language`, { language: 'am' }))).toBe(403);
    const updated = await patient.json<{ preferredLanguage: string }>(patient.put(`/api/v1/patients/${p1.id}/language`, { language: 'am' }));
    expect(updated.preferredLanguage).toBe('am');
    await patient.json(patient.put(`/api/v1/patients/${p1.id}/language`, { language: 'en' }));
  });

  // ------------------------------------------------------------------ Access log and admin isolation
  test('K1 the access log shows views, changes and blocked attempts to the patient only', async () => {
    const patient = need(s.patient, 'patient'), a = need(s.a, 'doctor A'), b = need(s.b, 'doctor B'), p1 = need(s.p1, 'patient 1');
    const log = await patient.json<{ content: { action: string; outcome: string; actorEmail: string }[] }>(patient.get(`/api/v1/patients/${p1.id}/access-log?size=100`));
    expect(log.content.some((e) => e.outcome === 'DENIED' && e.actorEmail === DR_B.email)).toBe(true);
    expect(log.content.some((e) => e.action === 'ALLERGY_RECORD' && e.actorEmail === DR_A.email)).toBe(true);
    expect(log.content.some((e) => e.action === 'SHARE_GRANT')).toBe(true);
    await a.json(a.get(`/api/v1/patients/${p1.id}/access-log`));
    expect(await status(b.get(`/api/v1/patients/${p1.id}/access-log`))).toBe(403);
    expect(await status(need(s.staff, 'staff').get(`/api/v1/patients/${p1.id}/access-log`))).toBe(403);
  });

  test('K2 platform administrators cannot open patient records', async () => {
    const admin = need(s.admin, 'admin'), p1 = need(s.p1, 'patient 1');
    expect(await status(admin.get('/api/v1/patients'))).toBe(403);
    expect(await status(admin.get(`/api/v1/patients/${p1.id}`))).toBe(403);
    expect(await status(admin.get(`/api/v1/patients/${p1.id}/allergies`))).toBe(403);
    expect(await status(admin.get(`/api/v1/patients/${p1.id}/access-log`))).toBe(403);
  });

  test('K3 portal sections without a server yet answer 404, not an error', async () => {
    const patient = need(s.patient, 'patient'), p1 = need(s.p1, 'patient 1');
    for (const part of ['messages', 'invoices']) {
      expect(await status(patient.get(`/api/v1/patients/${p1.id}/${part}`)), part).toBe(404);
    }
  });

  test('L1 five wrong passwords lock an account; an emailed reset link sets a new password and unlocks it', async () => {
    const admin = need(s.admin, 'admin');
    const anon = await Session.anonymous();
    await anon.json(anon.post('/api/v1/onboarding/provider-applications', { email: DR_LOCK.email, password: PASSWORD, displayName: DR_LOCK.name }), 201);
    const pending = await admin.json<{ content: Application[] }>(admin.get('/api/v1/onboarding/provider-applications?status=PENDING&size=100'));
    await admin.json(admin.post(`/api/v1/onboarding/provider-applications/${need(pending.content.find((a) => a.email === DR_LOCK.email), 'lock app').id}/approve`));
    for (let i = 0; i < 5; i++) expect(await status(anon.loginRaw(DR_LOCK.email, `wrong-password-${i}`))).toBe(401);
    expect(await status(anon.loginRaw(DR_LOCK.email, PASSWORD))).toBe(429);
    // Unknown emails behave the same, so attackers cannot tell which accounts exist.
    for (let i = 0; i < 5; i++) expect(await status(anon.loginRaw(email('ghost'), 'wrong-password'))).toBe(401);
    expect(await status(anon.loginRaw(email('ghost'), 'wrong-password'))).toBe(429);

    const before = Date.now() - 1000;
    expect(await status(anon.post('/api/v1/auth/password-reset/request', { email: DR_LOCK.email }))).toBe(202);
    expect(await status(anon.post('/api/v1/auth/password-reset/request', { email: email('nobody') }))).toBe(202);
    const token = await emailToken(DR_LOCK.email, 'reset', before);
    expect(await status(anon.post('/api/v1/auth/password-reset/confirm', { token, password: 'short' }))).toBe(400);
    expect(await status(anon.post('/api/v1/auth/password-reset/confirm', { token, password: NEW_PASSWORD }))).toBe(204);
    expect(await status(anon.post('/api/v1/auth/password-reset/confirm', { token, password: NEW_PASSWORD }))).toBe(400);
    expect(await status(anon.loginRaw(DR_LOCK.email, PASSWORD))).toBe(401);
    await anon.dispose();
    const back = await Session.login(DR_LOCK.email, NEW_PASSWORD);
    await back.dispose();
  });

  test('K4 signing out ends the session', async () => {
    const session = await Session.login(PATIENT_EMAIL);
    await session.json(session.get('/api/v1/auth/me'));
    expect(await status(session.logout())).toBe(204);
    expect(await status(session.get('/api/v1/auth/me'))).toBe(401);
    await session.dispose();
  });
});

// ==================================================================== Browser (real UI)

/** Log out and wait until the server has ended the session and the sign-in form is back. */
async function signOut(page: Page) {
  await page.getByRole('button', { name: /log out/i }).first().click();
  await expect(page.locator('#login-email')).toBeVisible();
}

async function signIn(page: Page, mail: string, password = PASSWORD) {
  await page.goto('/');
  await page.locator('#login-email').fill(mail);
  await page.locator('#login-password').fill(password);
  await page.locator('.signin-submit').click();
}

function watchErrors(page: Page): string[] {
  const errors: string[] = [];
  page.on('pageerror', (e) => errors.push(`pageerror: ${e.message}`));
  // The browser also logs every non-2xx response as "Failed to load resource". Those are expected here
  // (401 before sign-in, 404 for sections not built yet); real script errors still fail the test.
  page.on('console', (m) => {
    if (m.type() === 'error' && !m.text().startsWith('Failed to load resource')) errors.push(`console: ${m.text()}`);
  });
  return errors;
}

test.describe('QA: screens', () => {
  test('U1 the sign-in page shows an error for a wrong password', async ({ page }) => {
    await signIn(page, ADMIN.email, 'definitely-wrong-password');
    await expect(page.getByRole('alert')).toBeVisible();
    await expect(page.locator('#login-email')).toBeVisible();
  });

  test('U2 the patient portal shows real data on every page without errors', async ({ page }) => {
    const errors = watchErrors(page);
    await signIn(page, PATIENT_EMAIL);
    await expect(page.getByRole('heading', { level: 1 })).toContainText('Abebe');
    await expect(page.locator('.appointment-hero')).toContainText(DR_A.name.split(' · ')[0]!);
    for (const [hash, text] of [['visits', 'Upcoming'], ['health', 'Penicillin'], ['medications', 'Amlodipine'],
      ['access', 'Blocked'], ['profile', '+251711000111'], ['results', 'Lipid panel'], ['messages', 'Ankle still swollen'], ['billing', 'Statements']] as const) {
      await page.evaluate((h) => { location.hash = h; }, hash);
      await expect(page.locator('.portal-main'), `#${hash}`).toContainText(text);
      await expect(page.locator('.banner.error'), `#${hash} error banner`).toHaveCount(0);
    }
    await page.evaluate(() => { location.hash = 'medications'; });
    await expect(page.locator('.refill-status.ok')).toContainText('Refill approved by');
    expect(errors).toEqual([]);
  });

  test('U3 the patient books a visit with the step-by-step scheduler', async ({ page }) => {
    await signIn(page, PATIENT_EMAIL);
    await page.getByRole('link', { name: 'Visits' }).first().click();
    await page.getByRole('button', { name: 'Schedule an appointment' }).first().click();
    await page.locator('#visit-date').fill(addisDate(5));
    await page.locator('.slot').first().click();
    await page.getByRole('button', { name: 'Book appointment' }).click();
    await expect(page.locator('.toast')).toContainText('booked');
  });

  test('U4 the doctor finds the patient by Fayda ID and adds to the health record', async ({ page }) => {
    const errors = watchErrors(page);
    await signIn(page, DR_A.email);
    await expect(page.locator('.stat-row')).toBeVisible();
    await page.locator('.shortcut-inner').getByText('Patients').click();
    await page.locator('.search input').fill(FAYDA);
    await page.getByText(`Abebe QA${RUN}`).click();
    await expect(page.locator('.chart-banner')).toContainText('Portal active');
    await page.getByRole('tab', { name: 'Health record' }).click();
    await expect(page.locator('.portal-main')).toContainText('Amlodipine');
    await page.locator('#al-sub').fill('Sulfa drugs');
    await page.locator('#al-sev').selectOption('MODERATE');
    await page.getByRole('button', { name: 'Add allergy' }).click();
    await expect(page.locator('.portal-main')).toContainText('Sulfa drugs');
    await page.getByRole('tab', { name: 'Visits' }).click();
    await page.locator('#v-when').fill(`${addisDate(-1)}T10:00`);
    await page.locator('#v-type').fill('UI recorded visit');
    await page.getByRole('button', { name: 'Save visit' }).click();
    await expect(page.locator('.portal-main')).toContainText('UI recorded visit');
    await page.locator('.shortcut-inner').getByText('Schedule').click();
    await expect(page.locator('.portal-main')).toContainText('08:00–17:00');
    expect(errors).toEqual([]);
  });

  test('U5 the doctor registers a patient in the form and is warned about a duplicate', async ({ page }) => {
    await signIn(page, DR_A.email);
    await page.locator('.shortcut-inner').getByText('Patients').click();
    await page.getByRole('button', { name: 'Register a patient' }).first().click();
    await page.locator('#r-given').fill('Duplicate');
    await page.locator('#r-family').fill('Check');
    await page.locator('#r-dob').fill('1984-03-12');
    await page.locator('#r-fayda').fill(FAYDA);
    await page.getByRole('button', { name: 'Register patient' }).click();
    await expect(page.getByRole('alert')).toContainText('already registered');
  });

  test('U6 the administrator approves a doctor in the screen', async ({ page }) => {
    const anon = await Session.anonymous();
    await anon.json(anon.post('/api/v1/onboarding/provider-applications', { email: DR_UI.email, password: PASSWORD, displayName: DR_UI.name }), 201);
    await anon.dispose();
    await signIn(page, ADMIN.email, ADMIN.password);
    const card = page.locator('.application', { hasText: DR_UI.name });
    await card.getByRole('button', { name: 'Approve' }).click();
    await expect(page.locator('.toast')).toContainText('approved');
  });

  test('U7 an invitation link opens the acceptance form and creates the account', async ({ page }) => {
    const a = await Session.login(DR_A.email);
    await a.json(a.post('/api/v1/invitations/staff', { email: STAFF_UI_EMAIL }), 201);
    const token = await invitationToken(STAFF_UI_EMAIL);
    await page.goto(`/#invite=${token}`);
    await expect(page).not.toHaveURL(/invite=/);
    await page.locator('#invite-email').fill(STAFF_UI_EMAIL);
    await page.locator('#invite-password').fill(PASSWORD);
    await page.locator('#invite-confirm').fill(`${PASSWORD}-typo`);
    await page.getByRole('button', { name: 'Accept invitation' }).click();
    await expect(page.getByRole('alert')).toContainText('do not match');
    await page.locator('#invite-confirm').fill(PASSWORD);
    await page.getByRole('button', { name: 'Accept invitation' }).click();
    // Accepting signs the new user straight in.
    await expect(page.locator('.portal-header')).toBeVisible();
    await expect(page.locator('.shortcut-inner')).toContainText('Today');
    const staff = await Session.login(STAFF_UI_EMAIL);
    await staff.json(staff.get('/api/v1/auth/me'));
    await staff.dispose();
    await a.dispose();
  });

  test('U7b an invitation opened while someone else is signed in asks them to sign out first', async ({ page }) => {
    const a = await Session.login(DR_A.email);
    await a.json(a.post('/api/v1/invitations/staff', { email: STAFF_SWITCH_EMAIL }), 201);
    const token = await invitationToken(STAFF_SWITCH_EMAIL);
    await signIn(page, DR_A.email);
    await expect(page.locator('.portal-header')).toBeVisible();
    await page.goto('about:blank');
    await page.goto(`/#invite=${token}`);
    const notice = page.getByTestId('invite-signed-in');
    await expect(notice).toContainText(`signed in as ${DR_A.email}`);
    await expect(page.locator('#invite-email')).toHaveCount(0);
    await notice.getByRole('button', { name: 'Sign out' }).click();
    await page.locator('#invite-email').fill(STAFF_SWITCH_EMAIL);
    await page.locator('#invite-password').fill(PASSWORD);
    await page.locator('#invite-confirm').fill(PASSWORD);
    await page.getByRole('button', { name: 'Accept invitation' }).click();
    await expect(page.locator('.portal-header')).toBeVisible();
    await a.dispose();
  });

  test('U9 two-step sign-in: turn it on, then sign in with a code or a recovery code', async ({ page }) => {
    const mail = email('dr.two.step');
    const anon = await Session.anonymous();
    const application = await anon.json<{ id: string }>(anon.post('/api/v1/onboarding/provider-applications',
      { email: mail, password: PASSWORD, displayName: 'Dr. Two Step' }), 201);
    await anon.dispose();
    const admin = await Session.login(ADMIN.email, ADMIN.password);
    await admin.json(admin.post(`/api/v1/onboarding/provider-applications/${application.id}/approve`));
    await admin.dispose();

    await signIn(page, mail);
    await expect(page.locator('.portal-header')).toBeVisible();
    // A second device signed in to the same account.
    const otherDevice = await Session.login(mail);
    expect((await otherDevice.get('/api/v1/auth/me')).status()).toBe(200);
    await page.getByRole('button', { name: 'Menu' }).click();
    await page.getByRole('link', { name: 'Sign-in security' }).click();
    const devices = page.getByTestId('signed-in-session');
    await expect(devices).toHaveCount(2);
    await expect(devices.filter({ hasText: 'This device' })).toHaveCount(1);
    const card = page.getByTestId('two-step-settings');
    await card.getByRole('button', { name: 'Turn on two-step sign-in' }).click();
    await expect(card.locator('img.two-step-qr')).toBeVisible();
    await card.getByText("Can't scan it? Type this key instead").click();
    const secret = (await card.getByTestId('two-step-key').innerText()).replace(/\s/g, '');
    await card.locator('#two-step-enable').fill('000000');
    await card.getByRole('button', { name: 'Turn on', exact: true }).click();
    await expect(card.getByRole('alert')).toContainText("didn't match");
    await card.locator('#two-step-enable').fill(totp(secret));
    await card.getByRole('button', { name: 'Turn on', exact: true }).click();
    await expect(card.locator('.recovery-codes code')).toHaveCount(10);
    const codes = await card.locator('.recovery-codes code').allInnerTexts();
    await expect(card.getByRole('button', { name: 'Continue' })).toBeDisabled();
    await card.getByLabel('I have saved my recovery codes').check();
    await card.getByRole('button', { name: 'Continue' }).click();
    await expect(card).toContainText('10 recovery codes left');

    // Password alone is no longer enough: nothing opens until the code is entered.
    const api = await Session.anonymous();
    expect(await status(api.loginRaw(mail, PASSWORD))).toBe(204);
    expect(await status(api.get('/api/v1/patients'))).toBe(403);
    await api.dispose();

    await signOut(page);
    await signIn(page, mail);
    await expect(page.getByRole('heading', { name: 'Enter your sign-in code' })).toBeVisible();
    await page.locator('#two-step-code').fill('123456');
    await page.getByRole('button', { name: 'Continue' }).click();
    await expect(page.getByRole('alert')).toContainText("didn't work");
    await page.locator('#two-step-code').fill(totp(secret, 1));
    await page.getByRole('button', { name: 'Continue' }).click();
    await expect(page.locator('.portal-header')).toBeVisible();

    await signOut(page);
    await signIn(page, mail);
    await page.getByRole('button', { name: "I don't have my phone" }).click();
    await page.locator('#two-step-code').fill(codes[0]);
    await page.getByRole('button', { name: 'Continue' }).click();
    await expect(page.locator('.portal-header')).toBeVisible();

    // Turning two-step sign-in on signed every other session out.
    expect((await otherDevice.get('/api/v1/auth/me')).status()).toBe(401);
    await otherDevice.dispose();
  });

  test('U10 connected mode: an admin connects a hospital EMR and its records show read-only in the chart', async ({ page, request }) => {
    const hospital = `QA Connected Hospital ${RUN}`;
    const patient = `Selam Connected${RUN}`;
    await signIn(page, ADMIN.email, ADMIN.password);
    await page.locator('.shortcut-inner').getByText('Facilities').click();
    await page.getByRole('button', { name: 'Add a facility' }).click();
    await page.locator('#fa-name').fill(hospital);
    await page.getByRole('button', { name: 'Add facility' }).click();
    await expect(page.getByRole('heading', { name: hospital })).toBeVisible();
    const system = page.getByTestId('record-system');
    await system.getByLabel(/In its own EMR/).check();
    await system.locator('#emr-name').fill('QA EMR');
    await system.getByRole('button', { name: 'Save' }).click();
    await expect(page.locator('.toast')).toContainText('Saved');
    await page.locator('#add-doctor').selectOption({ label: `${DR_A.name} (${DR_A.email})` });
    await page.getByRole('button', { name: 'Add', exact: true }).click();
    await expect(page.locator('.toast')).toContainText('added');
    const keys = page.getByTestId('integration-keys');
    await keys.locator('#key-name').fill('QA EMR');
    await keys.getByRole('button', { name: 'Create key' }).click();
    const key = (await page.getByTestId('issued-key').locator('code').innerText()).trim();
    expect(key).toMatch(/^mcfk_/);

    // The hospital's EMR sends a visit summary. It names Dr. A by email, so Dr. A gets the patient in MyChart.
    const bundle = { resourceType: 'Bundle', type: 'transaction', entry: [
      { resource: { resourceType: 'Patient', id: `qa-${RUN}`, name: [{ family: `Connected${RUN}`, given: ['Selam'] }], birthDate: '1995-07-20',
        identifier: [{ system: 'https://qa-hospital.example/mrn', value: `MRN-${RUN}` }] } },
      { resource: { resourceType: 'Practitioner', id: 'qa-dr-a', name: [{ text: 'Dr. Abeba' }], telecom: [{ system: 'email', value: DR_A.email }] } },
      { resource: { resourceType: 'Condition', id: `qa-cond-${RUN}`, subject: { reference: `Patient/qa-${RUN}` },
        code: { text: 'Asthma', coding: [{ system: 'http://hl7.org/fhir/sid/icd-10', code: 'J45.9' }] },
        clinicalStatus: { coding: [{ code: 'active' }] }, recorder: { reference: 'Practitioner/qa-dr-a' } } },
      { resource: { resourceType: 'MedicationRequest', id: `qa-rx-${RUN}`, status: 'active', intent: 'order',
        subject: { reference: `Patient/qa-${RUN}` }, medicationCodeableConcept: { text: 'Salbutamol inhaler' },
        requester: { reference: 'Practitioner/qa-dr-a' }, dosageInstruction: [{ text: '2 puffs when needed' }] } },
    ] };
    const sent = await request.post(`${BASE}/fhir/r4`, { headers: { Authorization: `Bearer ${key}`, 'Content-Type': 'application/fhir+json' }, data: bundle });
    expect(sent.status()).toBe(200);
    expect((await sent.json()).type).toBe('transaction-response');
    const refused = await request.post(`${BASE}/fhir/r4`, { headers: { Authorization: 'Bearer mcfk_wrong', 'Content-Type': 'application/fhir+json' }, data: bundle });
    expect(refused.status()).toBe(401);

    await signOut(page);
    await signIn(page, DR_A.email);
    await page.locator('.shortcut-inner').getByText('Patients').click();
    await page.locator('.search input').fill(`Connected${RUN}`);
    await page.getByText(patient).click();
    await page.getByRole('tab', { name: 'Health record' }).click();
    const issue = page.locator('li', { hasText: 'Asthma' });
    await expect(issue).toContainText(`From ${hospital}`);
    await expect(issue.getByRole('button', { name: 'Resolve' })).toHaveCount(0);
    await expect(page.locator('li', { hasText: 'Salbutamol inhaler' })).toContainText(`From ${hospital}`);

    // The timeline lists the same entries in date order, with the hospital and when it last sent records.
    await page.getByRole('tab', { name: 'Timeline' }).click();
    await expect(page.getByTestId('timeline-scope')).toContainText('Care at other places does not appear here');
    await expect(page.getByTestId('timeline-sources')).toContainText(hospital);
    await expect(page.getByTestId('timeline-sources')).toContainText('Last sent records');
    await expect(page.getByTestId('timeline-entry').filter({ hasText: 'Salbutamol inhaler' })).toContainText(`From ${hospital}`);
  });

  test('U18 a patient joins with the activation code the doctor printed', async ({ page }) => {
    const doctor = await Session.login(DR_A.email);
    const created = await doctor.json<{ id: string }>(doctor.post('/api/v1/patients',
      { givenName: 'Tigist', familyName: `Activation${RUN}`, dateOfBirth: '1999-09-09' }), 201);
    await doctor.dispose();
    await signIn(page, DR_A.email);
    await page.locator('.shortcut-inner').getByText('Patients').click();
    await page.locator('.search input').fill(`Activation${RUN}`);
    await page.getByText(`Tigist Activation${RUN}`).click();
    await page.getByRole('button', { name: 'Activation code' }).click();
    const slip = page.getByTestId('activation-slip');
    await expect(slip).toContainText('works once');
    const code = (await slip.locator('.activation-code').innerText()).trim();
    expect(code).toMatch(/^[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}$/);
    await signOut(page);

    const mail = email('tigist');
    await page.getByRole('button', { name: 'Sign up with an activation code' }).click();
    await page.locator('#activate-code').fill(code);
    await page.locator('#activate-dob').fill('1999-09-10');
    await page.locator('#activate-email').fill(mail);
    await page.locator('#activate-password').fill(PASSWORD);
    await page.locator('#activate-confirm').fill(PASSWORD);
    await page.getByRole('button', { name: 'Sign up', exact: true }).click();
    await expect(page.getByRole('alert')).toContainText("don't match");
    await page.locator('#activate-dob').fill('1999-09-09');
    await page.getByRole('button', { name: 'Sign up', exact: true }).click();
    await expect(page.locator('.portal-header')).toBeVisible();
    await expect(page.locator('.portal-main')).toContainText('Tigist');
    const patient = await Session.login(mail);
    expect((await patient.json<{ content: { id: string }[] }>(patient.get('/api/v1/patients'))).content[0].id).toBe(created.id);
    await patient.dispose();
  });

  test('U19 an organization gets its own administrator, who manages its members', async ({ page }) => {
    const group = `QA Health Group ${RUN}`;
    await signIn(page, ADMIN.email, ADMIN.password);
    await page.locator('.shortcut-inner').getByText('Organizations').click();
    await page.getByRole('button', { name: 'Add an organization' }).click();
    await page.locator('#org-name').fill(group);
    await page.locator('#org-kind').selectOption('HEALTH_SYSTEM');
    await page.getByRole('button', { name: 'Add', exact: true }).click();
    await expect(page.getByRole('heading', { name: group })).toBeVisible();
    await page.locator('#mem-email').fill(DR_A.email);
    await expect(page.locator('#mem-role')).toHaveValue('ADMIN');
    await page.getByRole('button', { name: 'Add member' }).click();
    await expect(page.getByTestId('organization-member')).toContainText(DR_A.email);
    await signOut(page);

    await signIn(page, DR_A.email);
    await page.locator('.shortcut-inner').getByText('Organization', { exact: true }).click();
    await expect(page.getByRole('heading', { name: group })).toBeVisible();
    await page.getByRole('tab', { name: 'Settings' }).click();
    await page.getByRole('button', { name: 'Staff, doctors and facilities' }).click();
    await page.locator('#mem-email').fill(DR_B.email);
    await page.locator('#mem-role').selectOption('CLINICIAN');
    await page.getByRole('button', { name: 'Add member' }).click();
    const doctorB = page.getByTestId('organization-member').filter({ hasText: DR_B.email });
    await expect(doctorB).toBeVisible();
    // An administrator can't change or remove their own membership; a doctor admin shows as Doctor · Administrator.
    const self = page.getByTestId('organization-member').filter({ hasText: DR_A.email });
    await expect(self.getByTestId('own-role')).toHaveText('Doctor · Administrator');
    await expect(self.locator('select')).toHaveCount(0);
    await expect(self.getByRole('button', { name: 'Remove' })).toHaveCount(0);
    await doctorB.getByRole('button', { name: 'Remove' }).click();
    await doctorB.getByRole('button', { name: 'Remove' }).click();
    await expect(page.getByTestId('organization-member').filter({ hasText: DR_B.email })).toHaveCount(0);
    await signOut(page);

    // A doctor who administers nothing has no Organization section.
    await signIn(page, DR_B.email);
    await expect(page.locator('.shortcut-inner')).toContainText('Patients');
    await expect(page.locator('.shortcut-inner').getByText('Organization', { exact: true })).toHaveCount(0);
  });

  test('U8 the portal fits a phone screen', async ({ browser }) => {
    const context = await browser.newContext({ viewport: { width: 360, height: 780 }, timezoneId: 'Africa/Addis_Ababa' });
    const page = await context.newPage();
    for (const mail of [PATIENT_EMAIL, DR_A.email]) {
      await signIn(page, mail);
      await expect(page.locator('.portal-main')).toBeVisible();
      await page.waitForTimeout(800);
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
      expect(overflow, `${mail} horizontal overflow`).toBeLessThanOrEqual(0);
      await signOut(page);
      await expect(page.locator('#login-email')).toBeVisible();
    }
    await context.close();
  });

  test('U9 a forgotten password is reset from the sign-in page and the emailed link', async ({ page }) => {
    await page.goto('/');
    await page.getByRole('button', { name: 'Forgot your password?' }).click();
    const before = Date.now() - 1000;
    await page.locator('#forgot-email').fill(DR_LOCK.email);
    await page.getByRole('button', { name: 'Send reset link' }).click();
    await expect(page.getByRole('status')).toContainText('we sent a reset link');
    const token = await emailToken(DR_LOCK.email, 'reset', before);
    await page.goto(`/#reset=${token}`);
    await page.locator('#reset-password').fill(`${NEW_PASSWORD}-ui`);
    await page.locator('#reset-confirm').fill(`${NEW_PASSWORD}-ui`);
    await page.getByRole('button', { name: 'Save new password' }).click();
    await expect(page.getByRole('status')).toContainText('password was changed');
    await page.locator('#login-email').fill(DR_LOCK.email);
    await page.locator('#login-password').fill(`${NEW_PASSWORD}-ui`);
    await page.locator('.signin-submit').click();
    await expect(page.locator('.portal-header')).toBeVisible();
  });

  test('U10 an expired session returns to the sign-in screen with a message', async ({ page }) => {
    await signIn(page, PATIENT_EMAIL);
    await expect(page.getByRole('heading', { level: 1, name: /Abebe/ })).toBeVisible();
    // End the session behind the page's back, as a timeout would.
    await page.evaluate(async () => {
      const token = await (await fetch('/api/v1/auth/csrf')).json() as { headerName: string; token: string };
      const response = await fetch('/api/v1/auth/logout', { method: 'POST', headers: { [token.headerName]: token.token } });
      if (response.status !== 204) throw new Error(`Session expiry setup failed: logout returned ${response.status}`);
    });
    await page.evaluate(() => { location.hash = 'access'; });
    await expect(page.locator('#login-email')).toBeVisible();
    await expect(page.getByRole('status')).toContainText('session ended');
  });

  test('U11 the doctor answers a message from the In Basket and the patient reads the reply', async ({ page, browser }) => {
    const errors = watchErrors(page);
    await signIn(page, DR_A.email);
    await page.getByRole('link', { name: 'In Basket' }).first().click();
    await page.getByRole('tab', { name: /Patient messages/ }).click();
    await page.locator('.inbox button', { hasText: 'Ankle still swollen' }).first().click();
    await expect(page.locator('.bubbles')).toContainText('a week after the sprain');
    await page.locator('#reply-body').fill('Yes, that can be normal. Keep it raised and come in if it gets worse.');
    await page.getByRole('button', { name: 'Send reply' }).click();
    await expect(page.locator('.bubbles li.mine')).toContainText('Keep it raised');
    expect(errors).toEqual([]);

    const patientPage = await (await browser.newContext()).newPage();
    // A deep link (like the one in the email alert) survives signing in.
    await patientPage.goto('/#messages');
    await patientPage.locator('#login-email').fill(PATIENT_EMAIL);
    await patientPage.locator('#login-password').fill(PASSWORD);
    await patientPage.locator('.signin-submit').click();
    await expect(patientPage.getByRole('heading', { name: 'Messages' })).toBeVisible();
    await patientPage.locator('.inbox button', { hasText: 'Ankle still swollen' }).first().click();
    await expect(patientPage.locator('.bubbles li.theirs')).toContainText('Keep it raised');
    await expect(patientPage.locator('#reply-body')).toBeVisible();
  });

  test('U12 the doctor enters and releases a result in the chart; the patient sees the flag', async ({ page, browser }) => {
    const errors = watchErrors(page);
    await signIn(page, DR_A.email);
    await page.locator('.shortcut-inner').getByText('Patients').click();
    await page.locator('.search input').fill(FAYDA);
    await page.getByText(`Abebe QA${RUN}`).click();
    await page.getByRole('tab', { name: 'Results' }).click();
    await page.getByRole('button', { name: 'Enter a result' }).click();
    await page.locator('#res-name').fill('Complete blood count');
    await page.getByLabel('Component 1 name').fill('Hemoglobin');
    await page.getByLabel('Component 1 value').fill('11.2');
    await page.getByLabel('Component 1 unit').fill('g/dL');
    await page.getByLabel('Component 1 low').fill('13.5');
    await page.getByLabel('Component 1 high').fill('17.5');
    await page.getByLabel('Component 2 name').fill('Malaria rapid test');
    await page.getByLabel('Component 2 value').fill('Negative');
    await page.locator('#res-note').fill('Your hemoglobin is a little low. Please start the iron tablets.');
    await page.getByRole('button', { name: 'Save and release to patient' }).click();
    await expect(page.locator('.toast')).toContainText('released');
    await page.locator('.result-head', { hasText: 'Complete blood count' }).click();
    await expect(page.locator('.result-table')).toContainText('Low');
    expect(errors).toEqual([]);

    const patientPage = await (await browser.newContext()).newPage();
    await patientPage.goto('/#results');
    await patientPage.locator('#login-email').fill(PATIENT_EMAIL);
    await patientPage.locator('#login-password').fill(PASSWORD);
    await patientPage.locator('.signin-submit').click();
    await patientPage.getByRole('button', { name: /Complete blood count/ }).click();
    await expect(patientPage.locator('.result-table')).toContainText('Low');
    await expect(patientPage.locator('.note')).toContainText('iron tablets');
  });

  test('U13 the patient pays a bill through the checkout and gets a printable receipt', async ({ page }) => {
    const errors = watchErrors(page);
    await page.goto('/#billing');
    await page.locator('#login-email').fill(PATIENT_EMAIL);
    await page.locator('#login-password').fill(PASSWORD);
    await page.locator('.signin-submit').click();
    await expect(page.locator('.balance')).toContainText('1,450.50');
    await page.getByRole('button', { name: 'Pay now' }).click();
    await page.getByLabel(/CBE Birr/).check();
    await page.getByRole('button', { name: 'Continue to payment' }).click();
    await page.getByRole('button', { name: 'Approve test payment' }).click();
    await expect(page.locator('.toast')).toContainText('Receipt MC-');
    await expect(page.locator('.balance')).toContainText('0.00');
    await page.getByRole('button', { name: /Receipt MC-/ }).first().click();
    await expect(page.locator('.receipt')).toContainText('Amount paid');
    expect(errors).toEqual([]);
  });

  test('U14 the patient turns on text alerts in their profile', async ({ page }) => {
    const errors = watchErrors(page);
    await page.goto('/#profile');
    await page.locator('#login-email').fill(PATIENT_EMAIL);
    await page.locator('#login-password').fill(PASSWORD);
    await page.locator('.signin-submit').click();
    const toggle = page.getByRole('switch', { name: 'Text message alerts' });
    await expect(toggle).toHaveAttribute('aria-checked', 'false');
    await toggle.click();
    await expect(page.locator('.toast')).toContainText('Text alerts are on');
    await expect(toggle).toHaveAttribute('aria-checked', 'true');
    await expect(page.locator('.portal-main')).toContainText('Texts we sent you');
    expect(errors).toEqual([]);
  });

  test('U15 a caregiver accepts family access from the emailed link and sees the patient', async ({ page }) => {
    const patient = await Session.login(PATIENT_EMAIL);
    const mine = await patient.json<{ content: { id: string }[] }>(patient.get('/api/v1/patients'));
    const before = Date.now() - 1000;
    await patient.json(patient.post(`/api/v1/patients/${mine.content[0]!.id}/proxies`, { email: CAREGIVER_EMAIL, relationship: 'CAREGIVER' }), 201);
    await patient.dispose();
    const token = await emailToken(CAREGIVER_EMAIL, 'proxy', before);

    const errors = watchErrors(page);
    await page.goto(`/#proxy=${token}`);
    await expect(page.getByRole('heading', { name: 'Accept family access' })).toBeVisible();
    await page.locator('#invite-email').fill(CAREGIVER_EMAIL);
    await page.locator('#invite-password').fill(PASSWORD);
    await page.locator('#invite-confirm').fill(PASSWORD);
    await page.getByRole('button', { name: 'Accept invitation' }).click();
    await expect(page.getByRole('heading', { level: 1 })).toContainText('Abebe');
    await page.evaluate(() => { location.hash = 'profile'; });
    await expect(page.locator('.portal-main')).toContainText('You have family access');
    expect(errors).toEqual([]);
  });

  test('U16 the patient portal works in Amharic with Ethiopian calendar dates', async ({ page }) => {
    const errors = watchErrors(page);
    await page.goto('/');
    await page.getByRole('button', { name: 'Switch to Amharic' }).click();
    await expect(page.getByRole('heading', { name: 'ግባ' })).toBeVisible();
    await page.locator('#login-email').fill(PATIENT_EMAIL);
    await page.locator('#login-password').fill(PASSWORD);
    await page.locator('.signin-submit').click();
    await expect(page.locator('.shortcut-inner')).toContainText('መልዕክቶች');
    await page.evaluate(() => { location.hash = 'results'; });
    // Dates use Ethiopian calendar month names.
    await expect(page.locator('.portal-main')).toContainText(/መስከረም|ጥቅምት|ኅዳር|ታኅሣሥ|ጥር|የካቲት|መጋቢት|ሚያዝያ|ግንቦት|ሰኔ|ሐምሌ|ነሐሴ|ጳጉሜ/);
    await page.getByRole('button', { name: 'ወደ እንግሊዝኛ ቀይር' }).click();
    await expect(page.locator('.shortcut-inner')).toContainText('Messages');
    expect(errors).toEqual([]);
  });

  test('U17 cancelling a visit asks on the page, not in a browser pop-up', async ({ page }) => {
    let popups = 0;
    page.on('dialog', (dialog) => { popups++; void dialog.dismiss(); });
    await signIn(page, PATIENT_EMAIL);
    await page.getByRole('link', { name: 'Visits' }).first().click();
    await expect(page.getByRole('button', { name: 'Schedule an appointment' }).first()).toBeVisible();
    const before = await page.locator('.card.visit').count();
    await page.getByRole('button', { name: 'Schedule an appointment' }).first().click();
    await page.locator('#visit-date').fill(addisDate(6));
    await page.locator('.slot').first().click();
    await page.getByRole('button', { name: 'Book appointment' }).click();
    await expect(page.locator('.toast')).toContainText('booked');
    // Wait for the list to reload with the new visit, so the buttons below belong to it.
    await expect(page.locator('.card.visit')).toHaveCount(before + 1);
    const visit = page.locator('.card.visit').last();
    await visit.getByRole('button', { name: 'Cancel', exact: true }).click();
    await visit.getByRole('button', { name: 'Keep' }).click();
    await expect(visit.getByRole('button', { name: 'Cancel visit' })).toHaveCount(0);
    await visit.getByRole('button', { name: 'Cancel', exact: true }).click();
    await visit.getByRole('button', { name: 'Cancel visit' }).click();
    await expect(page.locator('.toast')).toContainText('canceled');
    expect(popups).toBe(0);
  });
});

// Release 1.1 QA: the features added since the first QA pass, each as a person would use them, against the real stack.
test.describe('QA: release 1.1', () => {
  const fhir = (key: string) => ({ Authorization: `Bearer ${key}`, 'Content-Type': 'application/fhir+json' });
  /** A facility made through the admin API, with a connection key when its EMR sends anything. */
  async function facility(admin: Session, name: string, capabilities?: Record<string, string>) {
    const made = await admin.json<{ id: string }>(admin.post('/api/v1/admin/facilities',
      { name, type: 'CLINIC', ownership: 'PRIVATE', region: 'Addis Ababa', city: 'Addis Ababa' }), 201);
    let key = '';
    if (capabilities) {
      await admin.json(admin.put(`/api/v1/admin/facilities/${made.id}/capabilities`, capabilities));
      key = (await admin.json<{ key: string }>(admin.post(`/api/v1/admin/facilities/${made.id}/integration-keys`, { name: 'QA system' }), 201)).key;
    }
    return { id: made.id, key };
  }

  /** The demo patient's own record, found through their account, so these steps do not rely on earlier shared state. */
  async function ownRecord(patient: Session) {
    // Dr. A registered this patient as Abebe QA<run> in the first steps; family members they can see have other names.
    const page = await patient.json<{ content: { id: string; familyName: string }[] }>(patient.get('/api/v1/patients?page=0&size=100'));
    const own = page.content.find((p) => p.familyName === `QA${RUN}`);
    expect(own, 'the patient record linked to the demo patient account').toBeTruthy();
    return own!;
  }

  test('R1 the patient sees the whole record in date order on the Timeline, and can filter it', async ({ page }) => {
    const errors = watchErrors(page);
    await signIn(page, PATIENT_EMAIL);
    await page.getByRole('button', { name: 'Menu' }).click();
    await page.getByRole('link', { name: 'Timeline' }).click();
    await expect(page).toHaveURL(/#timeline$/);
    await expect(page.getByTestId('timeline-scope')).toContainText('Care at other places does not appear here');
    const entries = page.getByTestId('timeline-history').getByTestId('timeline-entry');
    await expect(entries.first()).toBeVisible();
    const total = await entries.count();
    expect(total).toBeGreaterThan(1);
    // Earlier steps recorded visits, health issues and a released result for this patient.
    await page.locator('#timeline-kind').selectOption('VISIT');
    await expect(entries.first()).toContainText('Visit');
    expect(await entries.count()).toBeLessThan(total);
    for (const text of await entries.allTextContents()) expect(text).toContain('Visit');
    await page.locator('#timeline-kind').selectOption('');
    await expect(entries).toHaveCount(total);
    // The unreleased-result rule holds here too: nothing marked "Not yet released" reaches the patient.
    await expect(page.getByText('Not yet released')).toHaveCount(0);
    // The same page from Health Summary.
    await page.getByRole('link', { name: 'Health Summary', exact: true }).first().click();
    await page.getByRole('link', { name: /See everything in date order/ }).click();
    await expect(page.getByTestId('timeline-scope')).toBeVisible();
    expect(errors).toEqual([]);
  });

  test('R2 a laboratory system sends results while the rest is charted in MyChart', async ({ page }) => {
    const admin = await Session.login(ADMIN.email, ADMIN.password);
    const lab = await facility(admin, `QA Lab ${RUN}`, { clinical: 'NATIVE', scheduling: 'NATIVE', refills: 'NATIVE', billing: 'NATIVE', results: 'EXTERNAL' });
    const subject = { reference: `Patient/lab-${RUN}` };
    const batch = { resourceType: 'Bundle', type: 'batch', entry: [
      { resource: { resourceType: 'Patient', id: `lab-${RUN}`, name: [{ family: `Lab${RUN}`, given: ['Hana'] }], birthDate: '1992-03-04' } },
      { resource: { resourceType: 'DiagnosticReport', id: `lab-rep-${RUN}`, status: 'final', subject, code: { text: 'Complete blood count' },
        effectiveDateTime: new Date(Date.now() - 3_600_000).toISOString(), conclusion: 'Normal.',
        contained: [{ resourceType: 'Observation', id: 'hb', code: { text: 'Hemoglobin' }, valueQuantity: { value: 13.4, unit: 'g/dL' } }],
        result: [{ reference: '#hb' }] } },
      { resource: { resourceType: 'Condition', id: `lab-cond-${RUN}`, subject, code: { text: 'Anemia' }, clinicalStatus: { coding: [{ code: 'active' }] } } },
    ] };
    const sent = await page.request.post(`${BASE}/fhir/r4`, { headers: fhir(lab.key), data: batch });
    expect(sent.status()).toBe(200);
    const statuses = ((await sent.json()) as { entry: { response: { status: string } }[] }).entry.map((e) => e.response.status);
    expect(statuses[0]).toMatch(/^20[01]/);
    expect(statuses[1]).toMatch(/^20[01]/);
    expect(statuses[2]).toMatch(/^4/);   // a health issue is charted in MyChart here, so the lab can't send one

    // MyChart doctors cannot type in a result for a facility whose own system sends them.
    const a = await Session.login(DR_A.email);
    const p1 = await a.json<{ id: string }>(a.post('/api/v1/patients', { givenName: 'Lensa', familyName: `Results${RUN}`, dateOfBirth: '1990-05-05' }), 201);
    expect(await status(a.post(`/api/v1/patients/${p1.id}/results`, {
      name: 'Typed CBC', collectedAt: new Date(Date.now() - 60_000).toISOString(), status: 'FINAL', release: false,
      performingFacilityId: lab.id, components: [{ name: 'Hemoglobin', value: '13', unit: 'g/dL', low: null, high: null, abnormal: false }],
    }))).toBe(400);

    // The admin screen shows Test results separately.
    await signIn(page, ADMIN.email, ADMIN.password);
    await page.locator('.shortcut-inner').getByText('Facilities').click();
    await page.locator('li', { hasText: `QA Lab ${RUN}` }).getByRole('button', { name: 'Manage' }).click();
    await expect(page.locator('#authority-results')).toHaveValue('EXTERNAL');
    await expect(page.locator('#authority-clinical')).toHaveValue('NATIVE');
    await a.dispose(); await admin.dispose();
  });

  test('R3 a facility records its Master Facility Register ID, one facility per ID', async ({ page }) => {
    const name = `QA Register Clinic ${RUN}`;
    const registerId = `QA-${RUN}`.toUpperCase();
    await signIn(page, ADMIN.email, ADMIN.password);
    await page.locator('.shortcut-inner').getByText('Facilities').click();
    await page.getByRole('button', { name: 'Add a facility' }).click();
    await page.locator('#fa-name').fill(name);
    await page.locator('#fa-register').fill(registerId);
    await page.getByRole('button', { name: 'Add facility' }).click();
    await expect(page.getByRole('heading', { name })).toBeVisible();
    await expect(page.locator('#fd-register')).toHaveValue(registerId);
    // Another facility cannot take the same ID, in any letter case.
    const admin = await Session.login(ADMIN.email, ADMIN.password);
    expect(await status(admin.post('/api/v1/admin/facilities', { name: `QA Copy ${RUN}`, type: 'CLINIC', ownership: 'PRIVATE',
      region: 'Addis Ababa', city: 'Addis Ababa', registerId: registerId.toLowerCase() }))).toBe(409);
    // Clearing it on the facility page frees it.
    const form = page.getByTestId('register-id');
    await form.locator('#fd-register').fill('');
    await form.getByRole('button', { name: 'Save' }).click();
    await expect(page.locator('.toast')).toContainText('Register ID removed');
    expect(await status(admin.post('/api/v1/admin/facilities', { name: `QA Copy ${RUN}`, type: 'CLINIC', ownership: 'PRIVATE',
      region: 'Addis Ababa', city: 'Addis Ababa', registerId }))).toBe(201);
    await admin.dispose();
  });

  test('R4 a second hospital sends the same person; the admin links the records, then undoes it', async ({ page }) => {
    const admin = await Session.login(ADMIN.email, ADMIN.password);
    const second = await facility(admin, `QA Second Hospital ${RUN}`, { clinical: 'EXTERNAL', scheduling: 'EXTERNAL', refills: 'EXTERNAL', billing: 'NATIVE' });
    await admin.dispose();
    // Same name and birth date as the patient the first hospital sent in U10: a possible duplicate, never linked by itself.
    const bundle = { resourceType: 'Bundle', type: 'transaction', entry: [
      { resource: { resourceType: 'Patient', id: `dup-${RUN}`, name: [{ family: `Connected${RUN}`, given: ['Selam'] }], birthDate: '1995-07-20',
        identifier: [{ system: 'https://qa-second.example/mrn', value: `S-${RUN}` }] } },
    ] };
    const sent = await page.request.post(`${BASE}/fhir/r4`, { headers: fhir(second.key), data: bundle });
    expect(sent.status()).toBe(200);

    await signIn(page, ADMIN.email, ADMIN.password);
    await page.locator('.shortcut-inner').getByText('Duplicates').click();
    const match = page.getByTestId('identity-match').filter({ hasText: `Connected${RUN}` });
    await expect(match).toBeVisible();
    await expect(match).toContainText('Same name and date of birth');
    await match.getByRole('button', { name: 'Same person' }).click();
    await match.getByRole('button', { name: 'Link records' }).click();
    await expect(page.locator('.toast')).toBeVisible();
    await expect(page.getByTestId('identity-match').filter({ hasText: `Connected${RUN}` })).toHaveCount(0);
    const decision = page.locator('li', { hasText: `Connected${RUN}` }).first();
    await decision.getByRole('button', { name: 'Undo link' }).click();
    await decision.getByRole('button', { name: 'Undo', exact: true }).click();
    await expect(page.locator('.toast')).toBeVisible();
    await expect(decision.getByRole('button', { name: 'Undo link' })).toHaveCount(0);
  });

  test('R5 the patient signs out one device, then every other device, from their profile', async ({ page }) => {
    await signIn(page, PATIENT_EMAIL);
    const phone = await Session.login(PATIENT_EMAIL);
    const tablet = await Session.login(PATIENT_EMAIL);
    expect(await status(phone.get('/api/v1/auth/me'))).toBe(200);
    await page.goto('/#profile');
    const devices = page.getByTestId('signed-in-session');
    await expect(devices.filter({ hasText: 'This device' })).toHaveCount(1);
    const before = await devices.count();
    expect(before).toBeGreaterThanOrEqual(3);
    const listedBefore = await phone.json<unknown[]>(phone.get('/api/v1/auth/sessions'));
    await devices.filter({ hasNotText: 'This device' }).first().getByRole('button', { name: 'Sign out' }).click();
    await expect(page.locator('.toast')).toContainText('signed out');
    await expect(devices).toHaveCount(before - 1).catch(async (error) => {
      // Diagnostics: which sessions the server listed before, and which it lists now.
      console.log('R5 before', JSON.stringify(listedBefore));
      console.log('R5 after', JSON.stringify(await tablet.json<unknown[]>(tablet.get('/api/v1/auth/sessions')).catch((e) => String(e))));
      throw error;
    });
    await page.getByRole('button', { name: 'Sign out everywhere else' }).click();
    await expect(page.locator('.toast')).toContainText('Signed out everywhere else');
    await expect(devices).toHaveCount(1);
    expect(await status(phone.get('/api/v1/auth/me'))).toBe(401);
    expect(await status(tablet.get('/api/v1/auth/me'))).toBe(401);
    // This device is still signed in.
    await page.reload();
    await expect(page.locator('.portal-header')).toBeVisible();
    await phone.dispose(); await tablet.dispose();
  });

  test('R6 starting a payment twice reuses the open checkout; staff see the payment record', async () => {
    const patient = await Session.login(PATIENT_EMAIL);
    const a = await Session.login(DR_A.email);
    const p1 = await ownRecord(patient);
    const base = `/api/v1/patients/${p1.id}/bills`;
    const bill = await a.json<{ id: string }>(a.post(base, { description: `QA reuse ${RUN}`, serviceDate: addisDate(0),
      dueDate: addisDate(30), amountEtb: '120' }), 201);
    const first = await patient.json<{ txRef: string }>(patient.post(`${base}/${bill.id}/payments`, { method: 'TELEBIRR' }), 201);
    const second = await patient.json<{ txRef: string }>(patient.post(`${base}/${bill.id}/payments`, { method: 'TELEBIRR' }), 201);
    expect(second.txRef).toBe(first.txRef);
    const records = await a.json<{ txRef: string; status: string }[]>(a.get(`/api/v1/patients/${p1.id}/payments`));
    expect(records.filter((r) => r.txRef === first.txRef)).toHaveLength(1);
    expect(records.find((r) => r.txRef === first.txRef)?.status).toBe('PENDING');
    // While a checkout is open the bill cannot be voided out from under the patient.
    expect(await status(a.put(`${base}/${bill.id}/void`, { reason: 'QA' }))).toBe(409);
    await patient.dispose(); await a.dispose();
  });

  test('R7 the administrator investigates in the Audit log and exports the results', async ({ page }) => {
    const errors = watchErrors(page);
    await signIn(page, ADMIN.email, ADMIN.password);
    await page.locator('.shortcut-inner').getByText('Audit log').click();
    await expect(page.locator('#au-actor')).toBeVisible();
    await expect(page.getByTestId('audit-row').first()).toBeVisible();
    // Earlier steps failed to sign in as the lockout doctor several times.
    await page.locator('#au-actor').fill(DR_LOCK.email);
    await page.locator('#au-action').selectOption('SIGN_IN');
    await page.locator('#au-outcome').selectOption('DENIED');
    await page.getByRole('button', { name: 'Search' }).click();
    const rows = page.getByTestId('audit-row');
    await expect(rows.first()).toContainText(DR_LOCK.email);
    for (const text of await rows.allInnerTexts()) expect(text).toContain('Denied');
    const href = await page.getByTestId('audit-export').getAttribute('href');
    expect(href).toContain('actor=');
    const csv = await page.request.get(`${BASE}${href}`);
    expect(csv.status()).toBe(200);
    const text = await csv.text();
    expect(text.split('\n')[0]).toBe('occurred_at,action,outcome,actor_email,actor_role,patient_id,resource_id,client_ip');
    expect(text).toContain(`SIGN_IN,DENIED,${DR_LOCK.email}`);
    // The search and the export are in the log too.
    await page.locator('#au-actor').fill(ADMIN.email);
    await page.locator('#au-action').selectOption('AUDIT_EXPORT');
    await page.locator('#au-outcome').selectOption('');
    await page.getByRole('button', { name: 'Search' }).click();
    await expect(page.getByTestId('audit-row').first()).toContainText('Access log exported');
    expect(errors).toEqual([]);
  });

  test('R8 doctors and non-admins cannot open the Audit log', async () => {
    const a = await Session.login(DR_A.email);
    const patient = await Session.login(PATIENT_EMAIL);
    for (const who of [a, patient]) {
      expect(await status(who.get('/api/v1/admin/audit'))).toBe(403);
      expect(await status(who.get('/api/v1/admin/audit/export'))).toBe(403);
    }
    await a.dispose(); await patient.dispose();
  });

  test('R9 the new pages fit a phone screen and load without script errors', async ({ browser }) => {
    const context = await browser.newContext({ viewport: { width: 360, height: 780 }, timezoneId: 'Africa/Addis_Ababa' });
    const page = await context.newPage();
    const errors = watchErrors(page);
    const check = async (label: string) => {
      await page.waitForTimeout(800);
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
      // Name the widest element past the edge so a failure says what to fix.
      const culprit = overflow <= 0 ? '' : await page.evaluate(() => {
        // The innermost elements past the edge, skipping ones inside a container that scrolls sideways by design.
        const scrolls = (el: Element | null): boolean => {
          for (let p = el?.parentElement; p; p = p.parentElement) {
            if (['auto', 'scroll', 'hidden'].includes(getComputedStyle(p).overflowX)) return true;
          }
          return false;
        };
        const past = Array.from(document.querySelectorAll('body *')).filter((el) =>
          el.getBoundingClientRect().right > window.innerWidth + 0.5 && !scrolls(el));
        return past.filter((el) => !past.some((other) => other !== el && el.contains(other))).slice(0, 4)
          .map((el) => `${el.tagName.toLowerCase()}.${(el as HTMLElement).className} "${(el.textContent ?? '').slice(0, 50)}"`).join(' | ');
      });
      expect(overflow, `${label}: horizontal overflow from ${culprit}`).toBeLessThanOrEqual(0);
    };
    await signIn(page, PATIENT_EMAIL);
    await page.goto('/#timeline');
    await expect(page.getByTestId('timeline-scope')).toBeVisible();
    await check('patient timeline');
    await page.goto('/#profile');
    await expect(page.getByTestId('signed-in-sessions')).toBeVisible();
    await check('patient profile with devices');
    await signOut(page);
    await signIn(page, ADMIN.email, ADMIN.password);
    await page.getByRole('navigation', { name: 'Sections' }).getByRole('link', { name: 'Audit log' }).click();
    await expect(page.getByTestId('audit-row').first()).toBeVisible();
    await check('admin audit log');
    expect(errors).toEqual([]);
    await context.close();
  });
});

// The hospital front desk, end to end: invited by the hospital's administrator, it registers a patient, books them
// with a doctor, bills them and takes cash, and closes the day. It never sees the health record.
test.describe('QA: front desk', () => {
  test('F1 an administrator invites front desk staff, who register, book, bill and take cash', async ({ page }) => {
    const deskEmail = email('front.desk');
    const hospital = `QA Front Desk Hospital ${RUN}`;
    const patientFamily = `Desk${RUN}`;
    const admin = await Session.login(ADMIN.email, ADMIN.password);
    const facility = await admin.json<{ id: string; organizationId: string }>(admin.post('/api/v1/admin/facilities',
      { name: hospital, type: 'HOSPITAL', ownership: 'PRIVATE', region: 'Addis Ababa', city: 'Addis Ababa' }), 201);
    const a = await Session.login(DR_A.email);
    const doctor = (await a.json<{ providers: { id: string; displayName: string }[] }>(a.get('/api/v1/access/context'))).providers[0];
    const windows = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']
      .map((dayOfWeek) => ({ dayOfWeek, startTime: '08:00', endTime: '17:00' }));
    await a.json(a.put(`/api/v1/providers/${doctor.id}/availability`, { windows }));
    expect(await status(admin.put(`/api/v1/admin/facilities/${facility.id}/providers/${doctor.id}`, {}))).toBeLessThan(300);

    // The administrator invites the front desk from the organization page.
    await signIn(page, ADMIN.email, ADMIN.password);
    await page.locator('.shortcut-inner').getByText('Organizations').click();
    await page.getByTestId('organization-row').filter({ hasText: hospital }).getByRole('button', { name: 'Open' }).click();
    const before = Date.now() - 1000;
    const invite = page.getByTestId('invite-staff');
    await invite.locator('#inv-email').fill(deskEmail);
    await invite.locator('#inv-role').selectOption('FRONT_DESK');
    await invite.getByRole('button', { name: 'Send invitation' }).click();
    await expect(page.locator('.toast')).toContainText('Invitation sent');
    await expect(page.getByTestId('pending-invitation').filter({ hasText: deskEmail })).toContainText('Front desk');
    await signOut(page);

    // The invited person sets a password and lands on the front desk.
    const token = await emailToken(deskEmail, 'staff', before);
    await page.goto(`/#staff=${token}`);
    await page.locator('#invite-email').fill(deskEmail);
    await page.locator('#invite-password').fill(PASSWORD);
    await page.locator('#invite-confirm').fill(PASSWORD);
    await page.getByRole('button', { name: 'Accept invitation' }).click();
    const desk = page.getByTestId('front-desk');
    await expect(desk).toBeVisible();
    await expect(desk).toContainText(hospital);

    // The desk opens on today's queue; patients are registered from the Patients tab.
    await expect(desk.getByTestId('queue')).toBeVisible();
    await page.getByRole('tab', { name: 'Patients' }).click();
    // Register a new patient with the hospital's number.
    await desk.getByRole('button', { name: 'Register a new patient' }).click();
    await page.locator('#fd-given').fill('Hirut');
    await page.locator('#fd-family').fill(patientFamily);
    await page.locator('#fd-dob').fill('1991-06-15');
    await page.locator('#fd-number').fill(`FD-${RUN}`);
    await page.getByRole('button', { name: 'Register', exact: true }).click();
    await expect(page.locator('.toast')).toContainText('registered');
    const panel = page.getByTestId('desk-patient-panel');
    await expect(panel).toContainText(`Hirut ${patientFamily}`);
    await expect(panel).toContainText(`FD-${RUN}`);

    // Book with the hospital's doctor tomorrow.
    const book = panel.getByTestId('desk-book');
    await book.locator('#bk-doctor').selectOption(doctor.id);
    await book.locator('#bk-date').fill(addisDate(1));
    await book.locator('.slot').first().click();
    await expect(page.locator('.toast')).toContainText('Booked');
    await expect(panel.getByTestId('desk-appointment')).toHaveCount(1);

    // Bill and take cash at the counter.
    await panel.getByRole('button', { name: 'New bill' }).click();
    await page.locator('#nb-desc').fill('Card and consultation');
    await page.locator('#nb-amount').fill('250');
    await page.getByRole('button', { name: 'Add bill' }).click();
    await expect(page.locator('.toast')).toContainText('Bill added');
    const bill = panel.getByTestId('desk-bill').filter({ hasText: 'Card and consultation' });
    await bill.getByRole('button', { name: 'Take payment' }).click();
    await bill.getByRole('button', { name: /received/ }).click();
    await expect(page.getByTestId('counter-receipt')).toContainText(/Receipt MC-\d{4}-\d{6}/);
    await expect(bill).toContainText('Paid, receipt MC-');

    // The day's payments, and tomorrow's schedule.
    await page.getByRole('tab', { name: 'Payments today' }).click();
    await expect(page.getByTestId('day-total')).toContainText('250');
    await expect(page.getByTestId('cashier-total')).toContainText(deskEmail);
    await page.getByRole('tab', { name: 'Appointments' }).click();
    await page.locator('#sc-date').fill(addisDate(1));
    await expect(page.getByTestId('desk-schedule-row').filter({ hasText: patientFamily })).toContainText(doctor.displayName.split(' · ')[0]);

    // The desk never opens the health record; the doctor now has the patient.
    const staff = await Session.login(deskEmail);
    const found = await staff.json<{ id: string }[]>(staff.get(`/api/v1/front-desk/${facility.organizationId}/patients?q=${patientFamily}`));
    expect(found).toHaveLength(1);
    for (const path of ['', '/conditions', '/medications', '/results', '/timeline']) {
      expect(await status(staff.get(`/api/v1/patients/${found[0].id}${path}`)), `front desk ${path}`).toBe(403);
    }
    expect(await status(a.get(`/api/v1/patients/${found[0].id}`))).toBe(200);
    await staff.dispose(); await a.dispose(); await admin.dispose();
  });

  test('F3 the hospital adds its own doctors from its Organization page', async ({ page }) => {
    const hospital = `QA Front Desk Hospital ${RUN}`;
    await signIn(page, ADMIN.email, ADMIN.password);
    await page.locator('.shortcut-inner').getByText('Organizations').click();
    await page.getByTestId('organization-row').filter({ hasText: hospital }).getByRole('button', { name: 'Open' }).click();
    const card = page.getByTestId('organization-doctors');
    await expect(card.getByTestId('organization-doctor')).toHaveCount(1);
    await card.getByText('Add a doctor who already has a MyChart account').click();
    const add = card.getByTestId('add-doctor');
    await add.locator('#doc-email').fill('someone-not-a-doctor@example.test');
    await add.getByRole('button', { name: 'Add doctor' }).click();
    await expect(page.locator('.banner.error, .field-error').first()).toContainText('No approved MyChart doctor');
    await add.locator('#doc-email').fill(DR_B.email);
    await add.getByRole('button', { name: 'Add doctor' }).click();
    await expect(page.locator('.toast')).toContainText('added');
    await expect(card.getByTestId('organization-doctor')).toHaveCount(2);
    const staff = await Session.login(email('front.desk'));
    const facility = (await staff.json<{ organizationId: string }[]>(staff.get('/api/v1/organizations/mine')))[0];
    const desk = await staff.json<{ doctors: { name: string }[] }>(staff.get(`/api/v1/front-desk/${facility.organizationId}`));
    expect(desk.doctors).toHaveLength(2);
    await staff.dispose();
  });

  test('F4 the hospital invites a new doctor, who starts working there without MyChart review', async ({ page }) => {
    const hospital = `QA Front Desk Hospital ${RUN}`;
    const doctorEmail = email('hospital.doctor');
    await signIn(page, ADMIN.email, ADMIN.password);
    await page.locator('.shortcut-inner').getByText('Organizations').click();
    await page.getByTestId('organization-row').filter({ hasText: hospital }).getByRole('button', { name: 'Open' }).click();
    const form = page.getByTestId('invite-doctor');
    const before = Date.now() - 1000;
    await form.locator('#idoc-name').fill(`Dr. Hiwot QA${RUN} · Pediatrics`);
    await form.locator('#idoc-email').fill(doctorEmail);
    await form.locator('#idoc-licence').fill(`MOH-${RUN}`);
    await form.getByRole('button', { name: 'Invite doctor' }).click();
    await expect(page.locator('.toast')).toContainText('Invitation sent');
    await expect(page.getByTestId('pending-doctor').filter({ hasText: doctorEmail })).toContainText(`Dr. Hiwot QA${RUN}`);
    await signOut(page);

    await page.goto(`/#staff=${await emailToken(doctorEmail, 'staff', before)}`);
    await page.locator('#invite-email').fill(doctorEmail);
    await page.locator('#invite-password').fill(PASSWORD);
    await page.locator('#invite-confirm').fill(PASSWORD);
    await page.getByRole('button', { name: 'Accept invitation' }).click();
    // A doctor's workspace, straight away.
    await expect(page.getByRole('navigation', { name: 'Sections' }).getByRole('link', { name: 'Schedule' })).toBeVisible();
    const desk = await Session.login(email('front.desk'));
    const org = (await desk.json<{ organizationId: string }[]>(desk.get('/api/v1/organizations/mine')))[0];
    const doctors = await desk.json<{ doctors: { name: string }[] }>(desk.get(`/api/v1/front-desk/${org.organizationId}`));
    expect(doctors.doctors.map((d) => d.name)).toContain(`Dr. Hiwot QA${RUN} · Pediatrics`);
    await desk.dispose();
  });

  test('W1 a walk-in is checked in, gets a number, and a doctor calls them in and finishes', async ({ page }) => {
    const family = `Walk${RUN}`;
    // The front desk registers a walk-in and checks them in for any doctor.
    await signIn(page, email('front.desk'));
    await page.getByRole('tab', { name: 'Patients' }).click();
    await page.getByRole('button', { name: 'Register a new patient' }).click();
    await page.locator('#fd-given').fill('Lemlem');
    await page.locator('#fd-family').fill(family);
    await page.locator('#fd-dob').fill('1987-09-01');
    await page.getByRole('button', { name: 'Register', exact: true }).click();
    const checkIn = page.getByTestId('check-in');
    await checkIn.locator('#ci-department').selectOption('GENERAL_OPD');
    await checkIn.locator('#ci-reason').fill('Fever for two days');
    await checkIn.getByRole('button', { name: 'Check in' }).click();
    const ticket = page.getByTestId('queue-ticket');
    await expect(ticket).toContainText('Queue number');
    const number = (await ticket.locator('.queue-number').innerText()).trim();
    expect(number).toMatch(/^\d+$/);
    await page.getByRole('tab', { name: 'Queue today' }).click();
    await expect(page.getByTestId('queue-row').filter({ hasText: family })).toContainText('Waiting');
    await signOut(page);

    // Dr. A works at the hospital: the waiting room shows the walk-in; calling them in opens the chart.
    await signIn(page, DR_A.email);
    await page.getByRole('navigation', { name: 'Sections' }).getByRole('link', { name: 'Waiting room' }).click();
    const room = page.getByTestId('waiting-room-facility').filter({ hasText: `QA Front Desk Hospital ${RUN}` });
    const waiting = room.getByTestId('waiting-row').filter({ hasText: family });
    await expect(waiting).toContainText('Fever for two days');
    await waiting.getByRole('button', { name: 'Call in' }).click();
    await expect(page.locator('.toast')).toContainText(`Number ${number}`);
    await expect(page.getByRole('heading', { name: new RegExp(`Lemlem ${family}`) })).toBeVisible();
    await page.getByRole('navigation', { name: 'Sections' }).getByRole('link', { name: 'Waiting room' }).click();
    const withMe = page.getByTestId('waiting-room-facility').filter({ hasText: `QA Front Desk Hospital ${RUN}` })
      .getByTestId('with-me').filter({ hasText: family });
    await withMe.getByRole('button', { name: 'Done' }).click();
    await expect(page.locator('.toast')).toContainText(`Finished with Lemlem ${family}`);
    await signOut(page);

    // The desk sees them as seen.
    await signIn(page, email('front.desk'));
    await page.locator('summary', { hasText: 'Seen or left today' }).click();
    await expect(page.getByTestId('queue-row').filter({ hasText: family })).toContainText('Seen');
  });

  test('F5 a hospital administrator cannot remove or change their own membership', async ({ page }) => {
    const hospital = `QA Front Desk Hospital ${RUN}`;
    const adminEmail = email('hospital.admin');
    const admin = await Session.login(ADMIN.email, ADMIN.password);
    const orgs = await admin.json<{ id: string; name: string }[]>(admin.get('/api/v1/admin/organizations'));
    const org = orgs.find((o) => o.name === hospital)!;
    const before = Date.now() - 1000;
    await admin.json(admin.post(`/api/v1/organizations/${org.id}/invitations`, { email: adminEmail, role: 'ADMIN' }), 201);
    const visitor = await Session.anonymous();
    expect(await status(visitor.post('/api/v1/staff-invitations/accept', {
      token: await emailToken(adminEmail, 'staff', before), email: adminEmail, password: PASSWORD }))).toBe(204);
    await admin.dispose(); await visitor.dispose();

    await signIn(page, adminEmail);
    await page.getByRole('navigation', { name: 'Sections' }).getByRole('link', { name: 'Hospital' }).click();
    await page.getByRole('tab', { name: 'Settings' }).click();
    await page.getByRole('button', { name: 'Staff, doctors and facilities' }).click();
    const own = page.getByTestId('organization-member').filter({ hasText: adminEmail });
    await expect(own).toContainText('You');
    await expect(own.getByTestId('own-role')).toHaveText('Administrator');
    await expect(own.locator('select')).toHaveCount(0);
    await expect(own.getByRole('button', { name: 'Remove' })).toHaveCount(0);
    // A doctor here is shown as a doctor, with doctor choices only.
    const doctor = page.getByTestId('organization-member').filter({ hasText: 'Doctor' }).first();
    await expect(doctor.locator('select.role-select option')).toHaveText(['Doctor', 'Doctor · Administrator']);
  });

  test('H1 the hospital administrator sees today, the employees and the patients', async ({ page }) => {
    const family = `Walk${RUN}`;
    await signIn(page, email('hospital.admin'));
    await page.getByRole('navigation', { name: 'Sections' }).getByRole('link', { name: 'Hospital' }).click();
    const overview = page.getByTestId('console-overview');
    await expect(overview).toContainText('Patients today');
    expect(Number(await page.getByTestId('kpi-seen').locator('.kpi-value').innerText())).toBeGreaterThanOrEqual(1);
    await expect(page.getByTestId('kpi-collected')).toContainText('ETB');
    await expect(page.getByTestId('console-doctor').first()).toBeVisible();

    // Employees: the front desk's work this week, and their desk activity.
    await page.getByRole('tab', { name: 'Employees' }).click();
    const desk = page.getByTestId('console-employee').filter({ hasText: email('front.desk') });
    await expect(desk).toContainText('Front desk');
    await expect(desk).toContainText('check-ins');
    await page.getByRole('button', { name: /^Doctors \(/ }).click();
    await expect(page.getByTestId('console-employee').first()).toContainText('Doctor');
    await expect(page.getByTestId('console-employee').filter({ hasText: email('front.desk') })).toHaveCount(0);
    await page.getByRole('button', { name: /^Everyone/ }).click();
    await page.getByTestId('console-employee').filter({ hasText: email('front.desk') }).getByRole('button').click();
    await expect(page.getByTestId('console-employee-detail')).toContainText('Recent activity');
    await expect(page.getByTestId('employee-activity').filter({ hasText: 'Checked a patient in' }).first()).toBeVisible();
    await page.getByRole('button', { name: 'All employees' }).click();

    // Patients: the walk-in from W1, with their visit, opens on the front desk patient page with walk-in history.
    await page.getByRole('tab', { name: 'Patients' }).click();
    await page.getByLabel('Search patients').fill(family);
    await page.getByRole('button', { name: 'Search', exact: true }).click();
    const row = page.getByTestId('console-patient').filter({ hasText: family });
    await expect(row).toHaveCount(1);
    await expect(row.locator('td').nth(3)).toHaveText('1');
    await row.getByRole('button').click();
    await page.getByTestId('walk-in-history').locator('summary').click();
    await expect(page.getByTestId('walk-in-history')).toContainText('General OPD');

    // Settings keeps the organization page.
    await page.getByRole('tab', { name: 'Settings' }).click();
    await page.getByRole('button', { name: 'Staff, doctors and facilities' }).click();
    await expect(page.getByTestId('organization-member').first()).toBeVisible();
  });

  test('H3 the cashier closes their cash; the administrator sees payments, the cash count and reports, and downloads them', async ({ page }) => {
    await signIn(page, email('front.desk'));
    await page.getByRole('tab', { name: 'Payments today' }).click();
    const close = page.getByTestId('close-cash');
    await expect(close).toContainText('MyChart expects');
    await close.locator('#cc-counted').fill('0.50');
    await expect(close.getByRole('button', { name: 'Close my cash' })).toBeDisabled();
    await close.locator('#cc-note').fill('Synthetic count for the test');
    await close.getByRole('button', { name: 'Close my cash' }).click();
    await expect(page.getByTestId('cash-closed')).toContainText('You counted');
    await signOut(page);

    await signIn(page, email('hospital.admin'));
    await page.getByRole('navigation', { name: 'Sections' }).getByRole('link', { name: 'Hospital' }).click();
    await page.getByRole('tab', { name: 'Payments' }).click();
    const payments = page.getByTestId('console-payments');
    await expect(payments.getByTestId('pay-total')).toContainText('ETB');
    await expect(payments.getByTestId('cash-close-row').filter({ hasText: email('front.desk') })).toContainText('Synthetic count for the test');
    await expect(payments.getByTestId('payment-row').first()).toBeVisible();
    await payments.locator('#pay-method').selectOption('CARD');
    for (const row of await payments.getByTestId('payment-row').all()) await expect(row).toContainText('Card');
    const csv = await page.request.get((await payments.getByTestId('payments-csv').getAttribute('href'))!);
    expect(csv.status()).toBe(200);
    expect(csv.headers()['content-disposition']).toContain('mychart-payments-');
    expect((await csv.text()).replace(/^\uFEFF/, '')).toMatch(/^"Date and time","Receipt"/);

    await page.getByRole('tab', { name: 'Reports' }).click();
    const reports = page.getByTestId('console-reports');
    expect(Number(await reports.getByTestId('rep-checkins').locator('.kpi-value').innerText())).toBeGreaterThanOrEqual(1);
    await expect(reports.getByTestId('rep-department').first()).toBeVisible();
    await expect(reports.getByTestId('rep-day')).toHaveCount(7);
    await reports.locator('#rep-period').selectOption('today');
    await expect(reports.getByTestId('rep-day')).toHaveCount(1);
    const reportCsv = await page.request.get((await reports.getByTestId('report-csv').getAttribute('href'))!);
    expect(reportCsv.status()).toBe(200);
    expect(await reportCsv.text()).toContain('"Department"');
  });

  test('H2 the hospital console fits a phone screen', async ({ browser }) => {
    const context = await browser.newContext({ viewport: { width: 360, height: 780 }, timezoneId: 'Africa/Addis_Ababa' });
    const page = await context.newPage();
    await signIn(page, email('hospital.admin'));
    await page.getByRole('navigation', { name: 'Sections' }).getByRole('link', { name: 'Hospital' }).click();
    for (const tab of ['Overview', 'Employees', 'Patients', 'Payments', 'Reports', 'Settings']) {
      await page.getByRole('tab', { name: tab }).click();
      await page.waitForTimeout(600);
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
      expect(overflow, `${tab}: horizontal overflow`).toBeLessThanOrEqual(0);
    }
    await context.close();
  });

  test('S1 the administrator sets departments, numbers, receipts, hours and prices; the front desk uses them', async ({ page }) => {
    await signIn(page, email('hospital.admin'));
    await page.getByRole('navigation', { name: 'Sections' }).getByRole('link', { name: 'Hospital' }).click();
    await page.getByRole('tab', { name: 'Settings' }).click();
    const settings = page.getByTestId('general-settings');
    await settings.getByLabel('Dental').uncheck();
    await settings.locator('#hs-auto').check();
    await settings.locator('#hs-prefix').fill('E2E-');
    await settings.locator('#hs-next').fill('500');
    await expect(settings.getByTestId('number-preview')).toHaveText('E2E-000500');
    await settings.locator('#hs-rtin').fill('0012345678');
    await settings.locator('#hs-raddress').fill('Africa Avenue, Bole');
    await settings.locator('#hs-rfooter').fill('Thank you for choosing us');
    await settings.getByRole('button', { name: 'Set opening hours' }).click();
    await settings.getByTestId('hours-row').nth(6).getByRole('checkbox').check();
    await settings.getByTestId('hours-row').nth(6).getByRole('button', { name: '24 hours' }).click();
    for (let i = 0; i < 6; i++) await settings.getByTestId('hours-row').nth(i).getByRole('button', { name: '24 hours' }).click();
    await settings.getByRole('button', { name: 'Save settings' }).click();
    await expect(page.getByText('Settings saved.')).toBeVisible();

    const prices = page.getByTestId('price-list');
    await prices.getByRole('button', { name: 'Add a service' }).click();
    await prices.locator('#pr-name').fill(`Card fee ${RUN}`);
    await prices.locator('#pr-amount').fill('75');
    await prices.getByRole('button', { name: 'Add to price list' }).click();
    await expect(prices.getByTestId('price-item').filter({ hasText: `Card fee ${RUN}` })).toContainText('75.00');
    await signOut(page);

    // The front desk: open now, the next number, only the hospital's departments, the price list and the receipt header.
    await signIn(page, email('front.desk'));
    await expect(page.getByTestId('desk-hours')).toContainText('Open now');
    await page.getByRole('tab', { name: 'Patients' }).click();
    await page.getByRole('button', { name: 'Register a new patient' }).click();
    await expect(page.locator('#fd-number')).toHaveAttribute('placeholder', 'Leave empty for E2E-000500');
    await page.locator('#fd-given').fill('Numbered'); await page.locator('#fd-family').fill(`Settings${RUN}`);
    await page.locator('#fd-dob').fill('1992-03-03');
    await page.getByRole('button', { name: 'Register', exact: true }).click();
    await expect(page.locator('.details')).toContainText('E2E-000500');
    const departments = await page.getByTestId('check-in').locator('#ci-department option').allInnerTexts();
    expect(departments).not.toContain('Dental');
    expect(departments.length).toBeGreaterThan(3);
    await page.getByRole('button', { name: 'New bill' }).click();
    await page.locator('#nb-price').selectOption({ label: `Card fee ${RUN} · ETB 75.00` });
    await expect(page.locator('#nb-desc')).toHaveValue(`Card fee ${RUN}`);
    await expect(page.locator('#nb-amount')).toHaveValue('75');
    await page.getByRole('button', { name: 'Add bill' }).click();
    const bill = page.getByTestId('desk-bill').filter({ hasText: `Card fee ${RUN}` });
    await bill.getByRole('button', { name: 'Take payment' }).click();
    await bill.getByRole('button', { name: /Confirm .* received/ }).click();
    const receipt = page.getByTestId('counter-receipt');
    await expect(receipt.getByTestId('receipt-header')).toContainText('TIN 0012345678');
    await expect(receipt).toContainText('Thank you for choosing us');
  });

  test('J1 the front desk invites a patient to MyChart; the patient opens their account with their date of birth', async ({ page }) => {
    const invitee = email('invitee');
    await signIn(page, email('front.desk'));
    await page.getByRole('tab', { name: 'Patients' }).click();
    await page.getByRole('button', { name: 'Register a new patient' }).click();
    await expect(page.locator('#fd-dob')).toHaveAttribute('max', addisDate(-1));
    await page.locator('#fd-given').fill('Invitee'); await page.locator('#fd-family').fill(`Join${RUN}`);
    await page.locator('#fd-dob').fill('1987-07-07');
    await page.getByRole('button', { name: 'Register', exact: true }).click();
    const card = page.getByTestId('invite-to-mychart');
    await card.getByRole('button', { name: 'Invite to MyChart' }).click();
    await expect(card.getByLabel(/Text message/)).toBeDisabled();
    const before = Date.now();
    await card.locator('#inv-email').fill(invitee);
    await card.getByRole('button', { name: 'Send invitation' }).click();
    await expect(page.locator('.toast')).toContainText(`Invitation sent to ${invitee}`);
    await expect(page.getByTestId('invitation-pending')).toContainText(invitee);
    await signOut(page);

    await page.goto(`/#join=${await emailToken(invitee, 'join', before)}`);
    await expect(page.getByRole('heading', { name: 'Welcome, Invitee' })).toBeVisible();
    await page.locator('#invite-email').fill(invitee);
    await page.locator('#invite-dob').fill('1988-07-07');
    await page.locator('#invite-password').fill(PASSWORD);
    await page.locator('#invite-confirm').fill(PASSWORD);
    await page.getByRole('button', { name: 'Accept invitation' }).click();
    await expect(page.getByRole('alert')).toContainText("doesn't match");
    await page.locator('#invite-dob').fill('1987-07-07');
    await page.locator('#invite-password').fill(PASSWORD);
    await page.locator('#invite-confirm').fill(PASSWORD);
    await page.getByRole('button', { name: 'Accept invitation' }).click();
    await expect(page.locator('.p-welcome')).toContainText('Invitee');
    await signOut(page);

    await signIn(page, email('front.desk'));
    await page.getByRole('tab', { name: 'Patients' }).click();
    await page.getByRole('searchbox').or(page.getByLabel(/Search/)).first().fill(`Join${RUN}`);
    await page.keyboard.press('Enter');
    await page.getByText(`Invitee Join${RUN}`).first().click();
    await expect(page.locator('.details')).toContainText('Yes');
    await expect(page.getByTestId('invite-to-mychart')).toHaveCount(0);
  });

  test('D1 the patient downloads their record and asks for a correction; their doctor answers it', async ({ page }) => {
    await signIn(page, PATIENT_EMAIL);
    const switcher = page.locator('.switcher select');
    if (await switcher.count()) {
      const own = (await switcher.locator('option').allInnerTexts()).find((o) => o.includes(`QA${RUN}`));
      if (own) await switcher.selectOption({ label: own });
    }
    await page.getByRole('button', { name: 'Menu' }).click();
    await page.getByRole('link', { name: 'Your Data and Privacy' }).click();
    const data = page.getByTestId('your-data');

    const [readable] = await Promise.all([page.waitForEvent('download'), data.getByTestId('download-readable').click()]);
    expect(readable.suggestedFilename()).toMatch(/^mychart-record-.*\.html$/);
    expect(await (await readable.createReadStream()).toArray().then((c) => Buffer.concat(c).toString())).toContain('MyChart Ethiopia record of');
    const [file] = await Promise.all([page.waitForEvent('download'), data.getByTestId('download-json').click()]);
    const exported = JSON.parse(Buffer.concat(await (await file.createReadStream()).toArray()).toString()) as Record<string, unknown>;
    expect(Array.isArray(exported.allergies)).toBe(true);
    expect(Array.isArray(exported.whoViewedMyRecord)).toBe(true);

    const form = data.getByTestId('correction-form');
    await form.locator('#rr-area').selectOption('Allergies');
    await form.locator('#rr-details').fill(`QA ${RUN}: I am not allergic to peanuts; please remove it.`);
    await form.getByRole('button', { name: 'Send to my doctor' }).click();
    await expect(data.getByTestId('record-request').first()).toContainText('Waiting for an answer');
    await signOut(page);

    await signIn(page, DR_A.email);
    await page.getByRole('navigation', { name: 'Sections' }).getByRole('link', { name: 'In Basket' }).click();
    const request = page.getByTestId('inbox-record-request').filter({ hasText: `QA ${RUN}: I am not allergic` });
    await request.locator('textarea').fill('Removed peanuts from your allergies.');
    await request.getByRole('button', { name: 'Done: corrected' }).click();
    await expect(page.getByTestId('inbox-record-request').filter({ hasText: `QA ${RUN}: I am not allergic` })).toHaveCount(0);
    await signOut(page);

    await signIn(page, PATIENT_EMAIL);
    if (await switcher.count()) {
      const own = (await switcher.locator('option').allInnerTexts()).find((o) => o.includes(`QA${RUN}`));
      if (own) await switcher.selectOption({ label: own });
    }
    await page.getByRole('button', { name: 'Menu' }).click();
    await page.getByRole('link', { name: 'Your Data and Privacy' }).click();
    const answered = page.getByTestId('record-request').filter({ hasText: `QA ${RUN}: I am not allergic` });
    await expect(answered).toContainText('Done');
    await expect(answered).toContainText('Removed peanuts from your allergies.');
  });

  test('A1 staff screens switch to Amharic and back', async ({ page }) => {
    const problems: string[] = [];
    page.on('pageerror', (e) => problems.push(`pageerror: ${e.message}`));
    page.on('console', (m) => { if (m.type() === 'error') problems.push(`console: ${m.text()}`); });
    await signIn(page, email('front.desk'));
    await expect(page.getByRole('tab', { name: 'Queue today' })).toBeVisible();
    await page.getByRole('button', { name: 'Switch to Amharic' }).click();
    await expect(page.locator('html')).toHaveAttribute('lang', 'am');
    try {
      await expect(page.getByRole('tab', { name: 'የዛሬ ወረፋ' })).toBeVisible();
    } catch (failure) {
      console.log('A1 problems:', problems.join(' || '));
      console.log('A1 page text:', (await page.locator('body').innerText()).slice(0, 1500).replace(/\n+/g, ' | '));
      throw failure;
    }
    await expect(page.getByRole('heading', { name: 'እንግዳ መቀበያ' })).toBeVisible();
    await page.getByRole('tab', { name: 'ታካሚዎች' }).click();
    await expect(page.getByRole('button', { name: 'አዲስ ታካሚ መዝግብ' })).toBeVisible();
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(0);
    await page.getByRole('button', { name: 'ወደ እንግሊዝኛ ቀይር' }).click();
    await expect(page.getByRole('tab', { name: 'Queue today' })).toBeVisible();
  });

  test('F2 the front desk fits a phone screen', async ({ browser }) => {
    const context = await browser.newContext({ viewport: { width: 360, height: 780 }, timezoneId: 'Africa/Addis_Ababa' });
    const page = await context.newPage();
    const errors = watchErrors(page);
    await signIn(page, email('front.desk'));
    await expect(page.getByTestId('front-desk')).toBeVisible();
    for (const tab of ['Queue today', 'Patients', 'Appointments', 'Payments today']) {
      await page.getByRole('tab', { name: tab }).click();
      await page.waitForTimeout(600);
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
      expect(overflow, `${tab}: horizontal overflow`).toBeLessThanOrEqual(0);
    }
    expect(errors).toEqual([]);
    await context.close();
  });
});

// Electronic prescriptions, end to end: the patient picks a pharmacy and sends a prescription; the pharmacist prices
// it, marks it ready, and hands it over for the patient's pickup code.
test.describe('QA: pharmacy', () => {
  test('P1 a prescription goes from the patient to a pharmacy and is handed over with the pickup code', async ({ page }) => {
    const pharmacistEmail = email('pharmacist');
    const pharmacyName = `QA Pharmacy ${RUN}`;
    const medicine = `Amoxicillin QA${RUN}`;
    const admin = await Session.login(ADMIN.email, ADMIN.password);
    const pharmacy = await admin.json<{ id: string; organizationId: string }>(admin.post('/api/v1/admin/facilities', {
      name: pharmacyName, type: 'PHARMACY', ownership: 'PRIVATE', region: 'Addis Ababa', city: 'Addis Ababa',
      subCity: 'Bole', licenseNumber: `EFDA-${RUN}` }), 201);
    const before = Date.now() - 1000;
    await admin.json(admin.post(`/api/v1/organizations/${pharmacy.organizationId}/invitations`, { email: pharmacistEmail, role: 'PHARMACIST' }), 201);
    const token = await emailToken(pharmacistEmail, 'staff', before);
    const visitor = await Session.anonymous();
    expect(await status(visitor.post('/api/v1/staff-invitations/accept', { token, email: pharmacistEmail, password: PASSWORD }))).toBe(204);

    const patient = await Session.login(PATIENT_EMAIL);
    const records = await patient.json<{ content: { id: string; familyName: string }[] }>(patient.get('/api/v1/patients?page=0&size=100'));
    const own = records.content.find((p) => p.familyName === `QA${RUN}`);
    expect(own, 'the demo patient record').toBeTruthy();
    const a = await Session.login(DR_A.email);
    await a.json(a.post(`/api/v1/patients/${own!.id}/medications`, { name: medicine, dose: '500 mg capsule',
      instructions: '1 capsule 3 times a day for 7 days', startedOn: addisDate(0), refills: 0 }), 201);

    // The patient chooses the pharmacy and sends the prescription.
    await signIn(page, PATIENT_EMAIL);
    await page.goto('/#medications');
    const panel = page.getByTestId('prescriptions');
    await panel.getByRole('button', { name: /Choose a pharmacy|Change/ }).click();
    const picker = panel.getByTestId('pharmacy-picker');
    await picker.getByRole('searchbox').or(picker.getByLabel('Search pharmacies')).first().fill(`Pharmacy ${RUN}`);
    await picker.getByRole('button', { name: 'Search' }).click();
    await picker.getByTestId('pharmacy-option').filter({ hasText: pharmacyName }).getByRole('button', { name: 'Choose' }).click();
    await expect(page.locator('.toast')).toContainText(`${pharmacyName} is now the pharmacy`);
    await panel.locator('.send-row').filter({ hasText: medicine }).getByRole('button', { name: 'Send to a pharmacy' }).click();
    await panel.getByTestId('send-prescription').getByRole('button', { name: 'Send', exact: true }).click();
    await expect(page.locator('.toast')).toContainText('sent to');
    const order = panel.getByTestId('prescription-order').filter({ hasText: medicine });
    await expect(order).toContainText(/RX-\d{4}-\d{6}/);
    await expect(order).toContainText('waiting for the pharmacy');
    await signOut(page);

    // The pharmacist prices it and marks it ready.
    await signIn(page, pharmacistEmail);
    const desk = page.getByTestId('pharmacy-workspace');
    await expect(desk).toBeVisible();
    const card = desk.getByTestId('rx-card').filter({ hasText: medicine });
    await expect(card).toContainText('1 capsule 3 times a day');
    await card.getByLabel('Price (ETB)').fill('85');
    await card.getByRole('button', { name: 'Accept' }).click();
    await expect(page.locator('.toast')).toContainText('Accepted');
    await page.getByRole('tab', { name: 'Preparing' }).click();
    await desk.getByTestId('rx-card').filter({ hasText: medicine }).getByRole('button', { name: 'Ready for pickup' }).click();
    await expect(page.locator('.toast')).toContainText('is ready');
    await signOut(page);

    // The patient sees the price and the pickup code.
    await signIn(page, PATIENT_EMAIL);
    await page.goto('/#medications');
    const ready = page.getByTestId('prescription-order').filter({ hasText: medicine });
    await expect(ready).toContainText('Ready to pick up');
    await expect(ready).toContainText('85');
    // The pharmacy's bill can be paid in MyChart; this patient pays at the counter instead.
    await expect(ready.getByTestId('prescription-pay')).toContainText('Pay now in Billing');
    await page.getByRole('link', { name: 'Pay now in Billing' }).first().click();
    await expect(page.getByText(`${medicine} 500 mg capsule`).first()).toBeVisible();
    await page.goto('/#medications');
    const code = (await ready.getByTestId('pickup-code').locator('strong').innerText()).trim();
    expect(code).toMatch(/^\d{6}$/);
    await signOut(page);

    // The pharmacist hands it over for the code.
    await signIn(page, pharmacistEmail);
    await page.getByRole('tab', { name: 'Ready' }).click();
    const handover = page.getByTestId('rx-card').filter({ hasText: medicine });
    const codeBox = handover.getByLabel('Pickup code from the patient');
    await expect(codeBox).toBeEditable();
    await codeBox.fill(code);
    await expect(codeBox).toHaveValue(code);
    await handover.getByRole('button', { name: 'Hand over' }).click();
    await expect(page.locator('.toast, .banner.error').first()).toBeVisible();
    await expect(page.locator('.banner.error'), 'no error after hand-over').toHaveCount(0);
    await expect(page.locator('.toast')).toContainText('Handed over');
    await page.getByRole('tab', { name: 'Done' }).click();
    const done = page.getByTestId('rx-card').filter({ hasText: medicine });
    await expect(done).toContainText('Picked up');
    await expect(done.getByTestId('rx-payment')).toContainText(/Paid, receipt MC-\d{4}-\d{6}/);

    // The pharmacist never opens the record.
    const pharmacist = await Session.login(pharmacistEmail);
    for (const path of ['', '/medications', '/conditions', '/timeline']) {
      expect(await status(pharmacist.get(`/api/v1/patients/${own!.id}${path}`)), `pharmacist ${path}`).toBe(403);
    }
    await pharmacist.dispose(); await patient.dispose(); await a.dispose(); await admin.dispose(); await visitor.dispose();
  });

  test('P2 a pharmacy facility shows its setup, not clinic record settings', async ({ page }) => {
    await signIn(page, ADMIN.email, ADMIN.password);
    await page.locator('.shortcut-inner').getByText('Facilities').click();
    await page.locator('li', { hasText: `QA Pharmacy ${RUN}` }).getByRole('button', { name: 'Manage' }).click();
    const setup = page.getByTestId('pharmacy-setup');
    await expect(setup).toBeVisible();
    await expect(setup.locator('#ph-licence')).toHaveValue(`EFDA-${RUN}`);
    await expect(setup.getByTestId('pharmacy-ready')).toContainText('Can receive electronic prescriptions');
    await expect(page.getByTestId('record-system')).toHaveCount(0);
    await expect(page.getByText('Workflow authority')).toHaveCount(0);
    // Saving the register ID keeps the licence, and the licence card keeps the register ID.
    await page.getByTestId('register-id').locator('#fd-register').fill(`QA-PH-${RUN}`);
    await page.getByTestId('register-id').getByRole('button', { name: 'Save' }).click();
    await expect(page.locator('.toast')).toContainText('Register ID saved');
    await setup.locator('#ph-licence').fill(`EFDA-2-${RUN}`);
    await setup.getByRole('button', { name: 'Save' }).click();
    await expect(page.locator('.toast')).toContainText('Licence number saved');
    const admin = await Session.login(ADMIN.email, ADMIN.password);
    const facilities = await admin.json<{ content: { name: string; licenseNumber: string; registerId: string }[] }>(
      admin.get('/api/v1/admin/facilities?page=0&size=100'));
    const saved = facilities.content.find((f) => f.name === `QA Pharmacy ${RUN}`);
    expect(saved?.licenseNumber).toBe(`EFDA-2-${RUN}`);
    expect(saved?.registerId).toBe(`QA-PH-${RUN}`);
    await admin.dispose();
  });

  test('P3 the pharmacy manager is the store login and invites its own pharmacists', async ({ page }) => {
    const store = `QA Store Pharmacy ${RUN}`;
    const managerEmail = email('pharmacy.manager');
    const admin = await Session.login(ADMIN.email, ADMIN.password);
    await admin.json(admin.post('/api/v1/admin/facilities', { name: store, type: 'PHARMACY', ownership: 'PRIVATE',
      region: 'Addis Ababa', city: 'Addis Ababa', licenseNumber: `EFDA-S-${RUN}` }), 201);
    await admin.dispose();

    await signIn(page, ADMIN.email, ADMIN.password);
    await page.locator('.shortcut-inner').getByText('Organizations').click();
    await page.getByTestId('organization-row').filter({ hasText: store }).getByRole('button', { name: 'Open' }).click();
    const invite = page.getByTestId('invite-staff');
    // A pharmacy offers only its own roles, starting with the manager.
    await expect(invite.locator('#inv-role option')).toHaveText(['Pharmacy manager', 'Pharmacist']);
    await expect(invite.locator('#inv-role')).toHaveValue('ADMIN');
    const before = Date.now() - 1000;
    await invite.locator('#inv-email').fill(managerEmail);
    await invite.getByRole('button', { name: 'Send invitation' }).click();
    await expect(page.getByTestId('pending-invitation').filter({ hasText: managerEmail })).toContainText('Pharmacy manager');
    await signOut(page);

    await page.goto(`/#staff=${await emailToken(managerEmail, 'staff', before)}`);
    await page.locator('#invite-email').fill(managerEmail);
    await page.locator('#invite-password').fill(PASSWORD);
    await page.locator('#invite-confirm').fill(PASSWORD);
    await page.getByRole('button', { name: 'Accept invitation' }).click();
    await expect(page.getByTestId('pharmacy-workspace')).toContainText(store);

    // The manager invites a pharmacist from their own Organization page.
    await page.getByRole('navigation', { name: 'Sections' }).getByRole('link', { name: 'Organization' }).click();
    const own = page.getByTestId('invite-staff');
    await expect(own.locator('#inv-role')).toHaveValue('PHARMACIST');
    await own.locator('#inv-email').fill(email('store.pharmacist'));
    await own.getByRole('button', { name: 'Send invitation' }).click();
    await expect(page.locator('.toast')).toContainText('Invitation sent');
    await expect(page.getByTestId('pending-invitation').filter({ hasText: email('store.pharmacist') })).toContainText('Pharmacist');
  });
});
