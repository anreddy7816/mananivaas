import { createHmac } from 'node:crypto';
import { expect, test, type Page } from '@playwright/test';

// Admin MFA end to end (ADR-0012). Opt-in: needs a backend started with MFA_ENFORCED=true on a fresh dev DB,
// e.g. `E2E_MFA=1 npx playwright test m6-admin-mfa`. Enrols admin@lakeside.test, so do not reuse that DB for
// the other specs afterwards.
test.skip(!process.env.E2E_MFA, 'set E2E_MFA=1 with a backend running MFA_ENFORCED=true');
test.describe.configure({ mode: 'serial' });
// One enrolment per database: run on the desktop project only.
test.beforeEach(({}, testInfo) => test.skip(testInfo.project.name !== 'desktop', 'desktop only'));

const PASSWORD = process.env.DEMO_PASSWORD ?? 'Demo@12345';
const ADMIN = 'admin@lakeside.test';

function base32(s: string): Buffer {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  let bits = 0;
  let value = 0;
  const out: number[] = [];
  for (const c of s.replace(/\s/g, '').toUpperCase()) {
    value = (value << 5) | alphabet.indexOf(c);
    bits += 5;
    if (bits >= 8) {
      out.push((value >>> (bits - 8)) & 0xff);
      bits -= 8;
    }
  }
  return Buffer.from(out);
}

/** RFC 6238 code for the current step plus `offset` steps (the server accepts ±1 and never the same step twice). */
function totp(secret: string, offset = 0): string {
  const step = Math.floor(Date.now() / 1000 / 30) + offset;
  const msg = Buffer.alloc(8);
  msg.writeBigUInt64BE(BigInt(step));
  const h = createHmac('sha1', base32(secret)).update(msg).digest();
  const o = h[h.length - 1] & 0x0f;
  const bin = ((h[o] & 0x7f) << 24) | (h[o + 1] << 16) | (h[o + 2] << 8) | h[o + 3];
  return String(bin % 1_000_000).padStart(6, '0');
}

async function passwordStep(page: Page) {
  await page.goto('/login');
  await page.getByLabel('Email or mobile number').fill(ADMIN);
  await page.getByLabel('Password').fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
}

let secret = '';
let recovery: string[] = [];

test('an admin without two-step verification must set it up before any admin screen', async ({ page }) => {
  await passwordStep(page);
  await expect(page.getByRole('heading', { name: 'Two-step verification' })).toBeVisible();
  await expect(page.getByText(/needs two-step verification/)).toBeVisible();
  await page.goto('/'); // cannot escape to the dashboard
  await expect(page.getByRole('heading', { name: 'Two-step verification' })).toBeVisible();

  await page.getByLabel('Password').fill(PASSWORD);
  await page.getByRole('button', { name: 'Continue' }).click();
  secret = (await page.getByLabel('Setup key').textContent()) ?? '';
  expect(secret.replace(/\s/g, '')).toMatch(/^[A-Z2-7]{32}$/);
  await page.getByLabel('6-digit code').fill(totp(secret));
  await page.getByRole('button', { name: 'Turn on' }).click();

  await expect(page.getByText('Two-step verification is now on.')).toBeVisible();
  recovery = await page.getByRole('list', { name: 'Recovery codes' }).getByRole('listitem').allTextContents();
  expect(recovery).toHaveLength(10);
  await page.getByRole('button', { name: 'I have saved my codes' }).click();
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
});

test('signing in again needs the authenticator code; a wrong code is refused', async ({ page }) => {
  await passwordStep(page);
  await expect(page.getByRole('heading', { name: 'Enter your code' })).toBeVisible();
  await page.getByLabel('6-digit code').fill('000000');
  await page.getByRole('button', { name: 'Verify' }).click();
  await expect(page.getByRole('alert')).toContainText('That code did not work');
  await page.getByLabel('6-digit code').fill(totp(secret, 1)); // a later step than the one used at enrolment
  await page.getByRole('button', { name: 'Verify' }).click();
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
  await page.reload(); // refreshed session stays verified
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
});

test('a recovery code works once', async ({ page }) => {
  await passwordStep(page);
  await page.getByRole('button', { name: 'Lost your phone? Use a recovery code' }).click();
  await page.getByLabel('Recovery code').fill(recovery[0]);
  await page.getByRole('button', { name: 'Verify' }).click();
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
  await page.getByRole('button', { name: 'Sign out' }).click();

  await passwordStep(page);
  await page.getByRole('button', { name: 'Lost your phone? Use a recovery code' }).click();
  await page.getByLabel('Recovery code').fill(recovery[0]);
  await page.getByRole('button', { name: 'Verify' }).click();
  await expect(page.getByRole('alert')).toContainText('That code did not work');
});
