import { defineConfig, devices } from '@playwright/test';

/**
 * E2E runs against a live stack: backend on :8080 (dev profile with demo seed) and `npm run dev`.
 * Start the backend yourself (see README); Playwright starts Vite.
 */
export default defineConfig({
  testDir: './e2e',
  // The suite runs against the unbundled Vite dev server; first loads of lazy chunks can take a few seconds.
  timeout: 60_000,
  expect: { timeout: 15_000 },
  retries: 0,
  use: {
    baseURL: process.env.E2E_BASE_URL ?? 'http://localhost:5173',
    trace: 'retain-on-failure',
  },
  projects: [
    { name: 'mobile-360', use: { ...devices['Desktop Chrome'], viewport: { width: 360, height: 740 } } },
    { name: 'desktop', use: { ...devices['Desktop Chrome'] } },
  ],
  webServer: process.env.E2E_BASE_URL
    ? undefined
    : { command: 'npm run dev', url: 'http://localhost:5173', reuseExistingServer: true, timeout: 60_000 },
});
