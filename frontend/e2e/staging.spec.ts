import { expect, test } from '@playwright/test';
import type { APIRequestContext, APIResponse } from '@playwright/test';
import { ADMIN, BASE, PASSWORD, RUN, emailToken, totp } from './helpers';
import type { TestLabSummary } from '../src/api';

const loopback = ['localhost', '127.0.0.1', '[::1]'].includes(new URL(BASE).hostname);
test.use({
  ignoreHTTPSErrors: loopback, viewport: { width: 390, height: 844 },
  httpCredentials: process.env.E2E_GATE_OWNER_USER && process.env.E2E_GATE_OWNER_PASSWORD
    ? { username: process.env.E2E_GATE_OWNER_USER, password: process.env.E2E_GATE_OWNER_PASSWORD } : undefined,
});
test.skip(process.env.E2E_STAGING !== 'true', 'Opt-in synthetic-only staging smoke test');

async function csrf(api: APIRequestContext) {
  const response = await api.get('/api/v1/auth/csrf');
  expect(response.status()).toBe(200);
  const token = await response.json() as { headerName: string; token: string };
  return { [token.headerName]: token.token };
}

async function send(api: APIRequestContext, path: string, data?: unknown) {
  return api.post(path, { headers: await csrf(api), data });
}

async function json<T>(response: APIResponse, expected = 200): Promise<T> {
  expect(response.status(), await response.text()).toBe(expected);
  return response.json() as Promise<T>;
}

async function passwordLogin(api: APIRequestContext, email: string, password: string) {
  const response = await api.post('/api/v1/auth/login', { form: { email, password }, headers: await csrf(api) });
  expect(response.status()).toBe(204);
}

async function enroll(api: APIRequestContext) {
  const setup = await json<{ secret: string }>(await send(api, '/api/v1/auth/two-step/setup'));
  const enabled = await json<{ recoveryCodes: string[] }>(
    await send(api, '/api/v1/auth/two-step/enable', { code: totp(setup.secret) }));
  expect(enabled.recoveryCodes).toHaveLength(10);
}

function setting(name: string) {
  const value = process.env[name];
  if (!value) throw new Error(`Set ${name} for private staging QA`);
  return value;
}

test('synthetic staging enforces HTTPS/MFA and supports mobile patient access, outage recovery and logout', async ({ page, playwright }) => {
  test.setTimeout(120_000);
  expect(new URL(BASE).protocol).toBe('https:');
  setting('E2E_GATE_OWNER_USER');
  setting('E2E_GATE_OWNER_PASSWORD');
  const outsider = await playwright.request.newContext({ baseURL: BASE, ignoreHTTPSErrors: loopback,
    httpCredentials: { username: '', password: '' } });
  try {
    for (const path of ['/', '/api/v1/auth/csrf', '/actuator/health/readiness', '/fhir/r4/metadata', '/assets/test.js']) {
      const denied = await outsider.get(path);
      expect(denied.status()).toBe(401);
      expect(denied.headers()['www-authenticate']).toContain('Basic');
      expect(await denied.text()).not.toContain('MyChart Ethiopia');
    }
  } finally { await outsider.dispose(); }
  const cofounder = await playwright.request.newContext({ baseURL: BASE, ignoreHTTPSErrors: loopback,
    httpCredentials: { username: setting('E2E_GATE_COFOUNDER_USER'), password: setting('E2E_GATE_COFOUNDER_PASSWORD') } });
  try {
    expect((await cofounder.get('/api/v1/auth/csrf')).status()).toBe(200);
  } finally { await cofounder.dispose(); }
  const api = page.request;
  const health = await api.get('/actuator/health/readiness');
  expect(await health.json()).toEqual({ status: 'UP' });
  expect((await api.get('/api/v1/patients')).status()).toBe(401);
  expect((await api.get('/v3/api-docs')).status()).toBeGreaterThanOrEqual(400);
  const tokenResponse = await api.get('/api/v1/auth/csrf');
  expect(tokenResponse.headers()['strict-transport-security']).toContain('max-age=');
  expect(tokenResponse.headers()['content-security-policy']).toContain("default-src 'self'");
  const cookie = (await page.context().cookies()).find((item) => item.name === 'JSESSIONID');
  expect(cookie).toMatchObject({ secure: true, httpOnly: true, sameSite: 'Strict' });

  await passwordLogin(api, ADMIN.email, ADMIN.password);
  expect((await json<{ roles: string[] }>(await api.get('/api/v1/auth/me'))).roles).toContain('ROLE_TWO_STEP_SETUP');
  expect((await api.get('/api/v1/admin/facilities')).status()).toBe(403);
  await enroll(api);
  expect((await json<{ roles: string[] }>(await api.get('/api/v1/auth/me'))).roles).toContain('ROLE_PLATFORM_ADMIN');

  const sample = await json<TestLabSummary>(await api.get('/api/v1/admin/test-lab'));
  expect(sample.generation).toBe(1);
  expect(sample.accounts).toHaveLength(4);
  await page.goto('/');
  await page.getByRole('button', { name: 'Menu', exact: true }).click();
  await page.getByRole('complementary').getByRole('link', { name: 'Test Lab', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Synthetic clinic 1', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Reveal test password', exact: true }).click();
  const samplePassword = await page.getByLabel('Generated test password').inputValue();
  expect(samplePassword.length).toBe(32);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1)).toBe(true);
  const sampleDoctor = await playwright.request.newContext({ baseURL: BASE, ignoreHTTPSErrors: loopback,
    httpCredentials: { username: setting('E2E_GATE_OWNER_USER'), password: setting('E2E_GATE_OWNER_PASSWORD') } });
  try {
    await passwordLogin(sampleDoctor, sample.accounts[0].email, samplePassword);
    expect((await sampleDoctor.get('/api/v1/admin/test-lab')).status()).toBe(403);
    await enroll(sampleDoctor);
    const medications = await json<unknown[]>(await sampleDoctor.get(`/api/v1/patients/${sample.patientId}/medications`));
    expect(medications).toHaveLength(2);
    await page.getByLabel('Type RETIRE AND RECREATE to confirm').fill('RETIRE AND RECREATE');
    await page.getByRole('button', { name: 'Retire and create fresh clinic', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Synthetic clinic 2', exact: true })).toBeVisible();
    await expect(page.getByLabel('Generated test password')).toHaveCount(0);
    expect((await sampleDoctor.get('/api/v1/auth/me')).status()).toBe(401);
    const fresh = await json<TestLabSummary>(await api.get('/api/v1/admin/test-lab'));
    expect(fresh.patientId).not.toBe(sample.patientId);
  } finally { await sampleDoctor.dispose(); }

  const doctorEmail = `staging-doctor.${RUN}@qa.example.test`;
  const patientEmail = `staging-patient.${RUN}@qa.example.test`;
  const application = await json<{ id: string }>(await send(api, '/api/v1/onboarding/provider-applications',
    { email: doctorEmail, displayName: 'Synthetic staging doctor', password: PASSWORD }), 201);
  await json(await send(api, `/api/v1/onboarding/provider-applications/${application.id}/approve`));
  const doctor = await playwright.request.newContext({ baseURL: BASE, ignoreHTTPSErrors: loopback,
    httpCredentials: { username: setting('E2E_GATE_OWNER_USER'), password: setting('E2E_GATE_OWNER_PASSWORD') } });
  try {
    await passwordLogin(doctor, doctorEmail, PASSWORD);
    expect((await doctor.get('/api/v1/patients')).status()).toBe(403);
    await enroll(doctor);
    const patient = await json<{ id: string }>(await send(doctor, '/api/v1/patients',
      { givenName: 'Synthetic', familyName: 'StagingPatient', dateOfBirth: '1990-01-01' }), 201);
    await json(await send(doctor, `/api/v1/patients/${patient.id}/conditions`,
      { name: 'Synthetic staging health issue', onsetDate: '2026-01-01' }), 201);
    const since = Date.now();
    await json(await send(doctor, `/api/v1/invitations/patients/${patient.id}`, { email: patientEmail }), 201);
    const token = await emailToken(patientEmail, 'invite', since);
    expect((await send(api, '/api/v1/auth/logout')).status()).toBe(204);
    expect((await send(api, '/api/v1/invitations/accept', { token, email: patientEmail, password: PASSWORD })).status()).toBe(204);
    await passwordLogin(api, patientEmail, PASSWORD);
    expect((await json<{ roles: string[] }>(await api.get('/api/v1/auth/me'))).roles).toContain('ROLE_PATIENT');
    // Signed in once, the patient stays signed in whichever server answers (sessions live in the database).
    const servers = new Set<string>();
    for (let i = 0; i < 6; i++) {
      const me = await api.get('/api/v1/auth/me');
      expect(me.status(), `request ${i + 1} (${me.headers()['x-mychart-server']})`).toBe(200);
      servers.add(me.headers()['x-mychart-server'] ?? 'one server');
    }
    if (process.env.E2E_TWO_SERVERS === 'true') expect([...servers].sort()).toHaveLength(2);
    expect((await api.get('/api/v1/admin/facilities')).status()).toBe(403);

    await page.goto('/#health');
    await page.reload();
    await expect(page.getByText('Synthetic staging health issue', { exact: true })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1)).toBe(true);
    await page.context().setOffline(true);
    await page.getByRole('button', { name: 'Menu', exact: true }).click();
    await page.getByRole('link', { name: 'Timeline', exact: true }).click();
    await expect(page.getByRole('alert')).toContainText('Your timeline could not be loaded');
    await expect(page.getByTestId('timeline-entry')).toHaveCount(0);
    await page.context().setOffline(false);
    await page.getByRole('link', { name: 'Health Summary', exact: true }).first().click();
    await expect(page.getByText('Synthetic staging health issue', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: 'Menu', exact: true }).click();
    await page.getByRole('link', { name: 'Timeline', exact: true }).click();
    await expect(page.getByTestId('timeline-entry').filter({ hasText: 'Synthetic staging health issue' })).toBeVisible();
    await expect(page.getByRole('alert')).toHaveCount(0);
    await page.getByRole('button', { name: 'Log out', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Log in', exact: true })).toBeVisible();
    // Signed out on every server, not only the one that answered the sign-out.
    for (let i = 0; i < 4; i++) expect((await api.get(`/api/v1/patients/${patient.id}/conditions`)).status()).toBe(401);
    await expect(page.getByText('Synthetic staging health issue', { exact: true })).toHaveCount(0);
  } finally {
    await doctor.dispose();
  }
});
