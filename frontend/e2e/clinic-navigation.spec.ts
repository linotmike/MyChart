import { expect, test } from '@playwright/test';
import type { Page as BrowserPage } from '@playwright/test';
import type { Patient, Provider, ReviewItem } from '../src/api';
import type { TestLabSummary } from '../src/api';

test('staging administrators reveal synthetic logins and confirm safe fresh-clinic resets', async ({ page }) => {
  let clinic: TestLabSummary = {
    generation: 1, createdAt: '2026-12-21T08:00:00Z', providerId: 'sample-doctor', patientId: 'sample-patient',
    facilityId: 'sample-facility', accounts: [{ label: 'Doctor', email: 'doctor@synthetic.example.test' }],
  };
  let denyReveal = false;
  const resets: unknown[] = [];
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request(), path = new URL(request.url()).pathname;
    const json = (body: unknown, status = 200) => route.fulfill({ status, json: body });
    if (path === '/api/v1/auth/me') return json({ email: 'admin@example.test', roles: ['ROLE_PLATFORM_ADMIN'], testLabEnabled: true });
    if (path === '/api/v1/auth/csrf') return json({ headerName: 'X-CSRF-TOKEN', token: 'synthetic' });
    if (path === '/api/v1/auth/two-step') return json({ enabled: true, required: true, recoveryCodesLeft: 10 });
    if (path === '/api/v1/onboarding/provider-applications') return json({ content: [], totalElements: 0, totalPages: 0 });
    if (path === '/api/v1/admin/test-lab') return json(clinic);
    if (path === '/api/v1/admin/test-lab/credentials') {
      expect(request.headers()['x-csrf-token']).toBe('synthetic');
      expect(request.postDataJSON()).toEqual({ generation: clinic.generation });
      return denyReveal ? json({ detail: 'The sample clinic changed. Refresh the Test Lab before continuing.' }, 409)
        : json({ generation: clinic.generation, password: 'synthetic-generated-password', accounts: clinic.accounts });
    }
    if (path === '/api/v1/admin/test-lab/reset') {
      expect(request.headers()['x-csrf-token']).toBe('synthetic');
      resets.push(request.postDataJSON());
      clinic = { ...clinic, generation: 2, patientId: 'fresh-patient',
        accounts: [{ label: 'Doctor', email: 'doctor@fresh.example.test' }] };
      return json(clinic);
    }
    return json({ detail: `Unexpected test request: ${path}` }, 500);
  });
  await page.goto('/');
  await page.getByRole('link', { name: 'Test Lab', exact: true }).first().click();
  await expect(page.getByRole('heading', { name: 'Synthetic clinic 1', exact: true })).toBeVisible();
  await expect(page.getByLabel('Generated test password')).toHaveCount(0);
  await page.getByRole('button', { name: 'Reveal test password', exact: true }).click();
  await expect(page.getByLabel('Generated test password')).toHaveValue('synthetic-generated-password');
  const reset = page.getByRole('button', { name: 'Retire and create fresh clinic', exact: true });
  await expect(reset).toBeDisabled();
  await page.getByLabel('Type RETIRE AND RECREATE to confirm').fill('RETIRE AND RECREATE');
  await reset.click();
  await expect(page.getByRole('heading', { name: 'Synthetic clinic 2', exact: true })).toBeVisible();
  expect(resets).toEqual([{ generation: 1, confirmation: 'RETIRE AND RECREATE' }]);
  await expect(page.getByLabel('Doctor email')).toHaveValue('doctor@fresh.example.test');
  await expect(page.getByLabel('Generated test password')).toHaveCount(0);
  denyReveal = true;
  await page.getByRole('button', { name: 'Reveal test password', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('The sample clinic changed');
  await expect(page.getByLabel('Generated test password')).toHaveCount(0);
  await expect(page.getByRole('heading', { name: 'Synthetic clinic 2', exact: true })).toBeVisible();
});

const doctors: Provider[] = [{ id: 'doctor-a', displayName: 'Doctor A' }, { id: 'doctor-b', displayName: 'Doctor B' }];
const patient = (id: string, providerId = 'doctor-a'): Patient => ({
  id, givenName: id, familyName: 'Synthetic', dateOfBirth: '1990-01-01',
  nationalId: id === 'Patient12' ? '123456789012' : null, phoneNumber: null,
  ownerProviderId: providerId, accountLinked: false,
});

async function clinic(page: BrowserPage, staff = false, organizationAdmin = false) {
  const patients = Array.from({ length: 12 }, (_, i) => patient(`Patient${String(i + 1).padStart(2, '0')}`));
  patients.push(patient('SecondClinic', 'doctor-b'));
  const requests: string[] = [];
  const flags: ReviewItem[] = [{
    id: 'flag-b', patientId: 'SecondClinic', patientName: 'SecondClinic Synthetic', providerId: 'doctor-b',
    appointmentId: null, priority: 'HIGH', summary: 'Doctor B follow-up', details: 'Synthetic staff context',
    createdAt: '2026-12-21T08:00:00Z', createdBy: 'staff@example.test', reviewedAt: null, reviewedBy: null,
  }];
  let denyChart = false;
  let denyFlag = false;
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname;
    requests.push(`${request.method()} ${path}${url.search}`);
    const json = (body: unknown, status = 200) => route.fulfill({ status, json: body });
    if (path === '/api/v1/auth/me') return json({ email: 'clinic@example.test', roles: [staff ? 'ROLE_STAFF' : 'ROLE_PROVIDER'] });
    if (path === '/api/v1/auth/csrf') return json({ headerName: 'X-CSRF-TOKEN', token: 'synthetic' });
    if (path === '/api/v1/access/context') return json({ providers: staff ? doctors : [doctors[0]] });
    if (path === '/api/v1/providers') return json(doctors);
    if (path === '/api/v1/organizations/mine') return json(organizationAdmin
      ? [{ organizationId: 'org-a', organizationName: 'Synthetic Organization', role: 'ADMIN' }] : []);
    if (path === '/api/v1/organizations/org-a') return json({
      id: 'org-a', name: 'Synthetic Organization', kind: 'CLINIC', status: 'ACTIVE', facilities: [],
    });
    if (path === '/api/v1/organizations/org-a/members') return json([]);
    if (path === '/api/v1/auth/two-step') return json({ enabled: false, required: false, recoveryCodesRemaining: 0 });
    if (path === '/api/v1/inbox/refill-requests' || path === '/api/v1/messages/threads') return json([]);
    if (path === '/api/v1/patients') {
      if (request.method() === 'POST') {
        const created = { ...patient('Registered'), ...request.postDataJSON(), id: 'Registered' };
        patients.push(created);
        return json(created, 201);
      }
      const providerId = url.searchParams.get('providerId');
      const query = (url.searchParams.get('q') ?? '').toLowerCase().replace(/[\s-]/g, '');
      const visible = patients.filter((p) => (!providerId || p.ownerProviderId === providerId)
        && `${p.givenName}${p.familyName}${p.nationalId ?? ''}`.toLowerCase().includes(query));
      const index = Number(url.searchParams.get('page') ?? 0);
      return json({ content: visible.slice(index * 10, (index + 1) * 10), page: index, size: 10,
        totalElements: visible.length, totalPages: Math.ceil(visible.length / 10) });
    }
    const chart = /^\/api\/v1\/patients\/([^/]+)$/.exec(path);
    if (chart) {
      if (denyChart) return json({ detail: 'Access denied' }, 403);
      const found = patients.find((p) => p.id === chart[1]);
      return found ? json(found) : json({ detail: 'Patient not found' }, 404);
    }
    if (/\/patients\/[^/]+\/encounters$/.test(path)) return json({ content: [], totalElements: 0, totalPages: 0, page: 0, size: 10 });
    if (/\/patients\/[^/]+\/appointments$/.test(path) || path === '/api/v1/access/staff') return json([]);
    if (/\/access\/patients\/[^/]+\/(providers|booking-providers)$/.test(path)) {
      const id = path.split('/')[5];
      return json(doctors.filter((d) => d.id === patients.find((p) => p.id === id)?.ownerProviderId));
    }
    const createFlag = /^\/api\/v1\/dashboard\/providers\/([^/]+)\/patients\/([^/]+)\/review-items$/.exec(path);
    if (createFlag) {
      if (denyFlag) return json({ detail: 'Assignment revoked' }, 403);
      const body = request.postDataJSON();
      flags.push({ ...flags[0], ...body, id: 'new-flag', providerId: createFlag[1], patientId: createFlag[2],
        patientName: `${createFlag[2]} Synthetic`, reviewedAt: null });
      return route.fulfill({ status: 201, json: flags.at(-1) });
    }
    const complete = /^\/api\/v1\/dashboard\/review-items\/([^/]+)\/review$/.exec(path);
    if (complete) {
      const item = flags.find((f) => f.id === complete[1]);
      if (!item) return json({ detail: 'Item not found' }, 404);
      item.reviewedAt = '2026-12-21T09:00:00Z'; item.reviewedBy = 'staff@example.test';
      return json(item);
    }
    if (path === '/api/v1/organizations/org-a/console/overview') return json({ date: '2026-12-21',
      queue: { waiting: 0, withDoctor: 0, seen: 0, left: 0, averageWaitMinutes: null, longestWaitMinutes: null }, doctors: [],
      money: { cash: 0, card: 0, online: 0, total: 0, outstandingBills: 0, outstanding: 0 },
      patients: { registeredToday: 0, registeredThisWeek: 0, total: 0 },
      staff: { doctors: 0, frontDesk: 0, billing: 0, administrators: 1, pendingInvitations: 0 }, alerts: [] });
    const dashboard = /^\/api\/v1\/dashboard\/providers\/([^/]+)(\/review-items)?$/.exec(path);
    if (dashboard) {
      if (dashboard[2]) {
        const reviewed = url.searchParams.get('reviewed') === 'true';
        const content = flags.filter((f) => f.providerId === dashboard[1] && Boolean(f.reviewedAt) === reviewed
          && (url.searchParams.get('highOnly') !== 'true' || f.priority === 'HIGH'));
        return json({ content, page: 0, size: 10, totalElements: content.length, totalPages: content.length ? 1 : 0 });
      }
      const id = dashboard[1] === 'doctor-a' ? 'Patient12' : 'SecondClinic';
      return json({ date: '2026-12-21', timeZone: 'Africa/Addis_Ababa', upcomingThrough: '2027-01-20',
        changesSince: '2026-12-14T08:00:00Z', upcoming: [], recentChanges: [],
        today: [{ appointment: { id: `visit-${id}`, patientId: id, providerId: dashboard[1],
          startsAt: '2026-12-21T08:00:00Z', endsAt: '2026-12-21T08:30:00Z', status: 'SCHEDULED', source: 'Synthetic EMR' },
          patientName: `${id} Synthetic`, lastChangedAt: null, lastChange: null }] });
    }
    return json({ detail: `Unexpected test request: ${path}` }, 500);
  });
  await page.goto('/');
  await expect(page.getByRole('heading', { name: "Today's schedule" })).toBeVisible();
  return { requests, denyChart: () => { denyChart = true; }, allowChart: () => { denyChart = false; },
    denyFlag: () => { denyFlag = true; }, allowFlag: () => { denyFlag = false; } };
}

test('clinic charts, pagination and search work beyond the first ten patients', async ({ page }) => {
  const app = await clinic(page);
  await expect(page.locator('.schedule-list').getByText('From Synthetic EMR', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: /Patient12 Synthetic/ }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Patient12 Synthetic');
  expect(app.requests).toContain('GET /api/v1/patients/Patient12');
  await page.getByRole('button', { name: 'Back to patients', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Next patients' })).toBeEnabled();
  await expect(page.getByRole('button', { name: /Patient12 Synthetic/ })).toHaveCount(0);
  await page.getByRole('button', { name: 'Next patients' }).click();
  await expect(page.getByRole('button', { name: /Patient12 Synthetic/ })).toBeVisible();
  await page.getByRole('searchbox').fill('1234 5678 9012');
  await expect(page.getByRole('button', { name: /Patient12 Synthetic/ })).toBeVisible();
  await expect(page.getByText('1 patients · Page 1 of 1', { exact: true })).toBeVisible();
  expect(app.requests.some((r) => r.includes('q=1234+5678+9012'))).toBe(true);
  await page.getByRole('button', { name: /Patient12 Synthetic/ }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Patient12 Synthetic');
  await page.getByRole('link', { name: 'In Basket', exact: true }).first().click();
  await page.getByRole('tab', { name: 'Patient messages', exact: true }).click();
  await page.getByRole('button', { name: 'New message', exact: true }).click();
  await page.getByRole('searchbox').fill('Patient12');
  await expect(page.getByRole('combobox', { name: 'Patient', exact: true })).toContainText('Patient12 Synthetic');
  await page.getByRole('combobox', { name: 'Patient', exact: true }).selectOption('Patient12');
  await expect(page.getByRole('combobox', { name: 'Patient', exact: true })).toHaveValue('Patient12');
});

test('a newly registered patient opens directly instead of relying on the cached list', async ({ page }) => {
  await clinic(page);
  await page.getByRole('button', { name: 'Register a patient', exact: true }).click();
  await page.getByLabel('First name').fill('New');
  await page.getByLabel("Father's name").fill('Patient');
  await page.getByLabel('Date of birth', { exact: true }).fill('1990-01-01');
  await page.getByRole('button', { name: 'Register patient', exact: true }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('New Patient');
});

test('staff switch doctors and can flag and complete review for the selected doctor', async ({ page }) => {
  const app = await clinic(page, true);
  await page.getByRole('combobox', { name: 'Clinic doctor' }).selectOption('doctor-b');
  await expect(page.locator('.schedule-list').getByRole('button', { name: /SecondClinic Synthetic/ })).toBeVisible();
  await expect(page.getByRole('button', { name: /Patient12 Synthetic/ })).toHaveCount(0);
  await page.getByRole('link', { name: 'Patients', exact: true }).first().click();
  await expect(page.getByText('1 patients · Page 1 of 1', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: /SecondClinic Synthetic/ }).click();
  await page.getByRole('tab', { name: 'Flag for review' }).click();
  await expect(page.getByRole('heading', { name: 'Flag for Doctor B' })).toBeVisible();
  app.denyFlag();
  await page.getByLabel('Priority', { exact: true }).selectOption('HIGH');
  await page.getByLabel('Summary', { exact: true }).fill('New staff follow-up');
  await page.getByRole('button', { name: 'Flag item', exact: true }).click();
  await expect(page.getByRole('alert')).toHaveText('Assignment revoked');
  await expect(page.getByLabel('Summary', { exact: true })).toHaveValue('New staff follow-up');
  app.allowFlag();
  await page.getByRole('button', { name: 'Flag item', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Item flagged for review.');
  await page.getByRole('link', { name: 'In Basket', exact: true }).first().click();
  await expect(page.getByText('New staff follow-up', { exact: false })).toBeVisible();
  const existing = page.getByRole('listitem').filter({ hasText: 'Doctor B follow-up' });
  await existing.getByRole('button', { name: 'Mark reviewed' }).click();
  await page.getByLabel('Review queue', { exact: true }).selectOption('reviewed');
  await expect(page.getByText('Reviewed by staff@example.test', { exact: false })).toBeVisible();
  expect(app.requests).toContain('POST /api/v1/dashboard/providers/doctor-b/patients/SecondClinic/review-items');
  expect(app.requests.some((r) => r.includes('providerId=doctor-b'))).toBe(true);
});

test('denied chart lookup shows an error and can be retried', async ({ page }) => {
  const app = await clinic(page);
  app.denyChart();
  await page.getByRole('button', { name: /Patient12 Synthetic/ }).click();
  await expect(page.getByRole('alert')).toContainText('Access denied');
  await expect(page.getByRole('heading', { name: 'Patient12 Synthetic' })).toHaveCount(0);
  app.allowChart();
  await page.getByRole('button', { name: 'Try again', exact: true }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Patient12 Synthetic');
});

test('clinic organization and sign-in security remain accessible alongside the dashboard', async ({ page }) => {
  await clinic(page, false, true);
  await page.getByRole('link', { name: 'Organization', exact: true }).first().click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Synthetic Organization');
  await page.getByRole('button', { name: 'Menu', exact: true }).click();
  await page.getByRole('link', { name: 'Sign-in security', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Sign-in security', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Turn on two-step sign-in', exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'Today', exact: true }).first().click();
  await expect(page.getByRole('heading', { name: "Today's schedule" })).toBeVisible();
});

async function familyPortal(page: BrowserPage) {
  let failure: 'denied' | 'offline' | null = null;
  let hold = false;
  let release = () => {};
  await page.route('**/api/v1/**', async (route) => {
    const path = new URL(route.request().url()).pathname;
    const json = (body: unknown, status = 200) => route.fulfill({ status, json: body });
    if (path === '/api/v1/auth/me') return json({ email: 'family@example.test', roles: ['ROLE_PATIENT'] });
    if (path === '/api/v1/patients') return json({ content: ['Alpha', 'Beta'].map((name) => ({
      id: name, givenName: name, familyName: 'Synthetic', dateOfBirth: '1990-01-01',
      nationalId: null, phoneNumber: null,
    })) });
    if (path.endsWith('/encounters')) return json({ content: [], totalElements: 0, totalPages: 0, page: 0, size: 10 });
    if (path.endsWith('/medications')) {
      const name = path.split('/')[4];
      if (name === 'Beta') {
        if (hold) await new Promise<void>((resolve) => { release = resolve; });
        if (failure === 'denied') return json({ detail: 'Family access revoked' }, 403);
        if (failure === 'offline') return route.abort('internetdisconnected');
      }
      return json([{ id: `${name}-medicine`, name: `${name} medicine`, dose: '5 mg', instructions: 'Synthetic',
        prescribedBy: 'Synthetic clinician', startedOn: '2026-01-01', refillsLeft: 0 }]);
    }
    if (path.endsWith('/pharmacy-orders')) return json({ preferredPharmacy: null, orders: [] });
    if (path === '/api/v1/messages/threads' || /\/patients\/[^/]+\/(appointments|results|allergies|conditions|bills|refill-requests|providers)$/.test(path)) {
      return json([]);
    }
    return json({ detail: `Unexpected test request: ${path}` }, 500);
  });
  await page.goto('/#medications');
  await expect(page.getByRole('heading', { name: 'Alpha medicine 5 mg', exact: true })).toBeVisible();
  return {
    fail: (value: 'denied' | 'offline' | null) => { failure = value; },
    hold: () => { hold = true; },
    release: () => { hold = false; release(); },
  };
}

test('switching family records hides the previous chart while loading and ignores a late response', async ({ page }) => {
  const app = await familyPortal(page);
  app.hold();
  const pending = page.waitForRequest('**/patients/Beta/medications');
  await page.getByRole('combobox', { name: 'Viewing record of' }).selectOption('Beta');
  await pending;
  await expect(page.getByText('Loading your health record…', { exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Alpha medicine 5 mg', exact: true })).toHaveCount(0);
  await page.getByRole('combobox', { name: 'Viewing record of' }).selectOption('Alpha');
  await expect(page.getByRole('heading', { name: 'Alpha medicine 5 mg', exact: true })).toBeVisible();
  app.release();
  await expect(page.getByRole('heading', { name: 'Beta medicine 5 mg', exact: true })).toHaveCount(0);
  await page.getByRole('combobox', { name: 'Viewing record of' }).selectOption('Beta');
  await expect(page.getByRole('heading', { name: 'Beta medicine 5 mg', exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Alpha medicine 5 mg', exact: true })).toHaveCount(0);
});

for (const failure of ['denied', 'offline'] as const) {
  test(`a ${failure} family chart load never shows another patient's records and retry recovers`, async ({ page }) => {
    const app = await familyPortal(page);
    app.fail(failure);
    await page.getByRole('combobox', { name: 'Viewing record of' }).selectOption('Beta');
    await expect(page.getByRole('alert')).toContainText(failure === 'denied' ? 'Family access revoked' : 'Check your connection');
    await expect(page.getByRole('heading', { name: 'Alpha medicine 5 mg', exact: true })).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Request refill', exact: true })).toHaveCount(0);
    app.fail(null);
    await page.getByRole('button', { name: 'Try again', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Beta medicine 5 mg', exact: true })).toBeVisible();
    await expect(page.getByRole('alert')).toHaveCount(0);
    await expect(page.getByRole('heading', { name: 'Alpha medicine 5 mg', exact: true })).toHaveCount(0);
  });
}

test('patient controls respect disabled workflows and cancelled reminder history', async ({ page }) => {
  const unexpected: string[] = [];
  await page.route('**/api/v1/**', async (route) => {
    const path = new URL(route.request().url()).pathname;
    const json = (body: unknown, status = 200) => route.fulfill({ status, json: body });
    if (path === '/api/v1/auth/me') return json({ email: 'patient@example.test', roles: ['ROLE_PATIENT'] });
    if (path === '/api/v1/auth/csrf') return json({ headerName: 'X-CSRF-TOKEN', token: 'synthetic' });
    if (path === '/api/v1/auth/two-step') return json({ enabled: false, required: false, recoveryCodesRemaining: 0 });
    if (path === '/api/v1/auth/sessions') return json([{ id: 'synthetic-session-handle-000000', current: true,
      signedInAt: '2026-12-22T08:00:00Z', lastSeenAt: '2026-12-22T08:05:00Z', device: 'Chrome on Mac', ipAddress: '127.0.0.1' }]);
    if (path === '/api/v1/patients') return json({ content: [{
      id: 'sms-patient', givenName: 'Synthetic', familyName: 'Patient', dateOfBirth: '1990-01-01',
      nationalId: null, phoneNumber: '+251911234567', smsOptIn: false,
    }] });
    if (path === '/api/v1/patients/sms-patient/encounters') {
      return json({ content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 });
    }
    if (path === '/api/v1/patients/sms-patient/texts') return json([{
      id: 'cancelled-reminder', kind: 'APPOINTMENT_REMINDER', body: 'Synthetic cancelled reminder',
      status: 'CANCELLED', createdAt: '2026-12-22T08:00:00Z', sentAt: null,
    }]);
    if (path === '/api/v1/patients/sms-patient/medications') return json([{
      id: 'external-medication', name: 'Synthetic medication', dose: '5 mg', instructions: 'Synthetic instructions',
      prescribedBy: 'Synthetic clinician', startedOn: '2026-01-01', refillsLeft: 1, source: 'Synthetic facility', refillAllowed: false,
    }]);
    if (path === '/api/v1/patients/sms-patient/appointments') return json([{
      id: 'external-appointment', providerId: 'doctor-a', patientId: 'sms-patient', startsAt: '2031-01-01T08:00:00Z',
      endsAt: '2031-01-01T08:30:00Z', status: 'SCHEDULED', source: 'Synthetic facility', cancellationAllowed: false,
    }]);
    if (path === '/api/v1/patients/sms-patient/bills') return json([{
      id: 'disabled-checkout', description: 'Synthetic invoice', facility: 'Synthetic facility', serviceDate: '2026-01-01',
      dueDate: '2031-01-01', amountEtb: 100, currency: 'ETB', status: 'DUE', paymentAllowed: false,
    }]);
    if ([
      '/api/v1/patients/sms-patient/appointments', '/api/v1/patients/sms-patient/results',
      '/api/v1/patients/sms-patient/medications', '/api/v1/patients/sms-patient/allergies',
      '/api/v1/patients/sms-patient/conditions', '/api/v1/patients/sms-patient/bills',
      '/api/v1/patients/sms-patient/refill-requests', '/api/v1/patients/sms-patient/proxies',
      '/api/v1/patients/sms-patient/connected-facilities', '/api/v1/patients/sms-patient/facility-requests',
      '/api/v1/messages/threads', '/api/v1/access/patients/sms-patient/providers', '/api/v1/providers',
    ].includes(path)) return json([]);
    if (path === '/api/v1/patients/sms-patient/pharmacy-orders') return json({ preferredPharmacy: null, orders: [] });
    unexpected.push(path);
    return json({ detail: `Unexpected test request: ${path}` }, 500);
  });
  await page.goto('/#profile');
  await expect(page.getByRole('heading', { name: 'Personal Information', exact: true })).toBeVisible();
  const reminder = page.getByRole('listitem').filter({ hasText: 'Synthetic cancelled reminder' });
  await expect(reminder.locator('.badge')).toHaveText('Canceled');
  await expect(reminder).not.toContainText('Sending');
  await page.getByRole('link', { name: 'Medications', exact: true }).first().click();
  await expect(page.getByRole('button', { name: 'Request refill', exact: true })).toBeDisabled();
  await page.getByRole('link', { name: 'Visits', exact: true }).first().click();
  await expect(page.getByRole('button', { name: 'Ask to cancel', exact: true })).toBeDisabled();
  await page.getByRole('link', { name: 'Billing', exact: true }).first().click();
  await expect(page.getByRole('button', { name: 'Pay now', exact: true })).toBeDisabled();
  await expect(page.getByRole('button', { name: 'Pay', exact: true })).toBeDisabled();
  expect(unexpected).toEqual([]);
});

test('clinic billing selects an authorized institution and respects bill management permission', async ({ page }) => {
  await clinic(page);
  let created: unknown;
  await page.route('**/api/v1/patients/Patient12/bills**', async (route) => {
    const request = route.request();
    if (new URL(request.url()).pathname.endsWith('/facilities')) return route.fulfill({ json: [{ id: 'institution-a', name: 'Authorized institution' }] });
    if (request.method() === 'POST') {
      created = request.postDataJSON();
      return route.fulfill({ status: 201, json: { id: 'created' } });
    }
    return route.fulfill({ json: [
      { id: 'owned', description: 'Manageable invoice', facility: 'Authorized institution', serviceDate: '2026-01-01',
        dueDate: '2031-01-01', amountEtb: 100, currency: 'ETB', status: 'DUE', canManage: true },
      { id: 'not-owned', description: 'Unmanageable invoice', facility: 'Other institution', serviceDate: '2026-01-01',
        dueDate: '2031-01-01', amountEtb: 50, currency: 'ETB', status: 'DUE', canManage: false },
    ] });
  });
  await page.route('**/api/v1/patients/Patient12/payments', (route) => route.fulfill({ json: [] }));
  await page.getByRole('button', { name: /Patient12 Synthetic/ }).click();
  await page.getByRole('tab', { name: 'Billing', exact: true }).click();
  await expect(page.getByRole('listitem').filter({ hasText: 'Manageable invoice' }).getByRole('button', { name: 'Void…' })).toBeVisible();
  await expect(page.getByRole('listitem').filter({ hasText: 'Unmanageable invoice' }).getByRole('button', { name: 'Void…' })).toHaveCount(0);
  await page.getByLabel('Billing institution', { exact: true }).selectOption('institution-a');
  await page.getByLabel('Description', { exact: true }).fill('Institution service');
  await page.getByLabel('Amount (ETB)', { exact: true }).fill('75');
  await page.getByRole('button', { name: 'Create bill', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Bill created.');
  expect(created).toMatchObject({ facilityId: 'institution-a', description: 'Institution service', amountEtb: '75' });
});

test('administrators configure workflow authority and see synchronization failures without hiding load errors', async ({ page }) => {
  const unexpected: string[] = [];
  let failHistory = true;
  let capabilities = { clinical: 'EXTERNAL', scheduling: 'EXTERNAL', refills: 'EXTERNAL', billing: 'NATIVE' };
  const facility = { id: 'facility-a', name: 'Synthetic connected clinic', type: 'CLINIC', ownership: 'PRIVATE',
    region: 'Addis Ababa', city: 'Addis Ababa', status: 'ACTIVE', recordSystem: 'EXTERNAL', organizationId: null };
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    const json = (body: unknown, status = 200) => route.fulfill({ status, json: body });
    if (path === '/api/v1/auth/me') return json({ email: 'admin@example.test', roles: ['ROLE_PLATFORM_ADMIN'] });
    if (path === '/api/v1/auth/csrf') return json({ headerName: 'X-CSRF-TOKEN', token: 'synthetic' });
    if (path === '/api/v1/auth/two-step') return json({ enabled: false, required: false, recoveryCodesRemaining: 0 });
    if (path === '/api/v1/onboarding/provider-applications') return json({ content: [], totalElements: 0 });
    if (path === '/api/v1/admin/organizations' || path === '/api/v1/admin/providers') return json([]);
    if (path === '/api/v1/admin/facilities') return json({ content: [facility], totalElements: 1 });
    if (path === '/api/v1/facilities/facility-a') return json({ facility, providers: [] });
    if (path.endsWith('/connection')) return json({ facilityId: facility.id, recordSystem: 'EXTERNAL', capabilities });
    if (path.endsWith('/capabilities')) { capabilities = request.postDataJSON(); return json({ facilityId: facility.id, recordSystem: 'EXTERNAL', capabilities }); }
    if (path.endsWith('/integration-keys')) return json([]);
    if (path.endsWith('/synchronization')) return failHistory ? json({ detail: 'Synthetic history unavailable' }, 503)
      : json({ attempts: [{ id: 'failed-attempt', bundleType: 'transaction', status: 'FAILED', startedAt: '2026-12-22T08:00:00Z',
        finishedAt: '2026-12-22T08:01:00Z', accepted: 0, rejected: 0, errorCode: 'conflict' }],
        resources: [{ resourceType: 'Condition', externalId: 'external-condition', version: 'v2', sourceUpdatedAt: '2026-12-21T08:00:00Z', importedAt: '2026-12-22T08:00:00Z' }] });
    unexpected.push(path);
    return json({ detail: `Unexpected test request: ${path}` }, 500);
  });
  await page.goto('/');
  await page.getByRole('link', { name: 'Facilities', exact: true }).first().click();
  await page.getByRole('button', { name: 'Manage', exact: true }).click();
  const history = page.getByTestId('synchronization');
  await expect(history.getByRole('alert')).toHaveText('Synthetic history unavailable');
  await expect(history).not.toContainText('No import attempts yet.');
  failHistory = false;
  await history.getByRole('button', { name: 'Refresh history' }).click();
  await expect(history).toContainText('transaction · FAILED');
  await expect(history).toContainText('Error: conflict');
  await expect(history).toContainText('Condition/external-condition');
  await page.getByLabel('Refill requests', { exact: true }).selectOption('DISABLED');
  await expect(page.getByLabel('Billing', { exact: true }).locator('option[value="EXTERNAL"]')).toHaveCount(0);
  await page.getByRole('button', { name: 'Save workflow authority', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Workflow authority saved.');
  expect(capabilities.refills).toBe('DISABLED');
  expect(unexpected).toEqual([]);
});
