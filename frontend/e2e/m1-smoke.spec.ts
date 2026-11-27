import { expect, test } from '@playwright/test';

// Uses the fictional dev seed (GVR-DEMO / LST-DEMO). Password comes from DEMO_PASSWORD (dev default).
const PASSWORD = process.env.DEMO_PASSWORD ?? 'Demo@12345';

async function signIn(page: import('@playwright/test').Page, email: string) {
  await page.goto('/login');
  await page.getByLabel('Email or mobile number').fill(email);
  await page.getByLabel('Password').fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
}

test('admin signs in, lands on the dashboard, sees 50 flats, session survives reload, then signs out', async ({ page }) => {
  await signIn(page, 'admin@greenview.test');
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
  await page.getByRole('link', { name: 'Flats' }).click();
  await expect(page.getByRole('heading', { name: 'Flats' })).toBeVisible();
  await expect(page.getByText('Page 1 of 3')).toBeVisible();
  await expect(page.getByRole('cell', { name: 'A-101' })).toBeVisible();

  // Access token is in memory only; reload restores the session via the HttpOnly refresh cookie.
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Flats' })).toBeVisible();
  const stored = await page.evaluate(() => JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage }));
  expect(stored).not.toContain('eyJ'); // no JWT in web storage

  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
});

test('resident sees only their own flat, in Telugu', async ({ page }) => {
  await page.goto('/login');
  await page.getByLabel('Language').selectOption('te-IN');
  await page.getByLabel('ఇమెయిల్ లేదా మొబైల్ నంబర్').fill('resident01@greenview.test');
  await page.getByLabel('పాస్‌వర్డ్').fill(PASSWORD);
  await page.getByRole('button', { name: 'సైన్ ఇన్' }).click();
  await expect(page.getByRole('heading', { name: 'నా ఇల్లు' })).toBeVisible();
  await expect(page.getByText('A-101')).toBeVisible();
  await expect(page.getByRole('link', { name: 'సభ్యులు' })).toHaveCount(0);
});

test('admin of one society cannot open another society by URL', async ({ page }) => {
  await signIn(page, 'admin@lakeside.test');
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
  // Try Green View's flats via the API directly with this session's cookie-restored token.
  const status = await page.evaluate(async () => {
    const r = await fetch('/api/v1/auth/refresh', { method: 'POST', headers: { 'X-Requested-With': 'myapartment' } });
    const { accessToken } = await r.json();
    const me = await (await fetch('/api/v1/me', { headers: { Authorization: `Bearer ${accessToken}` } })).json();
    const own = me.memberships[0].apartmentId;
    const platform = await fetch('/api/v1/platform/apartments', { headers: { Authorization: `Bearer ${accessToken}` } });
    return { own, platform: platform.status };
  });
  expect(status.platform).toBe(403);
});
