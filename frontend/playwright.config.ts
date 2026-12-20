import { defineConfig, devices } from '@playwright/test';

// End-to-end tests against the real stack: Spring Boot backend, PostgreSQL, Mailpit and the Vite
// frontend. CI starts all of them (see .github/workflows/ci.yml, job "e2e"). Tests share state and
// run in order, like one long QA session.
// One id for the whole run. Set here, in the main process, so every worker (including one restarted
// after a failure) creates and signs in as the same synthetic users.
process.env.E2E_RUN ??= Date.now().toString(36);

export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 60_000,
  expect: { timeout: 10_000 },
  reporter: [['list'], ['html', { open: 'never', outputFolder: 'playwright-report' }], ['json', { outputFile: 'e2e-results.json' }]],
  use: {
    baseURL: process.env.E2E_BASE_URL ?? 'http://127.0.0.1:5173',
    timezoneId: 'Africa/Addis_Ababa',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    { name: 'desktop', use: { ...devices['Desktop Chrome'] } },
  ],
});
