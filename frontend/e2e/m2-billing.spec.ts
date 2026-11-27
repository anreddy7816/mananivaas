import { expect, test } from '@playwright/test';

// Read-only checks against the fictional dev seed (DemoBillingSeeder), so they can be re-run on the same DB.
// Seed figures (spec §3): 50 x ₹2,500 billed this month, 44 paid, ₹15,000 still due; 2 pending confirmations.
const PASSWORD = process.env.DEMO_PASSWORD ?? 'Demo@12345';

async function signIn(page: import('@playwright/test').Page, email: string) {
  await page.goto('/login');
  await page.getByLabel(/Language|భాష/).selectOption('en-IN'); // other specs may have saved Telugu for this user
  await page.getByLabel('Email or mobile number').fill(email);
  await page.getByLabel('Password').fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
}

test('dashboard shows server-computed collection figures', async ({ page }) => {
  await signIn(page, 'admin@greenview.test');
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
  const kpi = (label: string) => page.locator('.kpi', { has: page.getByText(label, { exact: true }) });
  await expect(kpi('Billed this month')).toContainText('₹1,25,000.00');
  await expect(kpi('Collected against this month')).toContainText('₹1,10,000.00');
  await expect(kpi('Still due this month')).toContainText('₹15,000.00');
  await expect(page.getByText(/2 payments are waiting for confirmation/)).toBeVisible();
});

test('treasurer sees dues, previews generation without writing, and sees the pending queue', async ({ page }) => {
  await signIn(page, 'treasurer@greenview.test');
  await page.getByRole('link', { name: 'Dues' }).click();
  await expect(page.getByRole('heading', { name: 'Dues' })).toBeVisible();
  await page.getByLabel('Status').selectOption('OVERDUE');
  await expect(page.getByRole('cell', { name: 'B-505' })).toBeVisible();

  await page.getByRole('button', { name: 'Preview' }).click();
  await expect(page.getByText(/0 new invoices/)).toBeVisible(); // this month is already billed

  await page.getByRole('link', { name: 'Payments', exact: true }).click();
  await page.getByLabel('Status').selectOption('PENDING_CONFIRMATION');
  await expect(page.getByRole('button', { name: 'Confirm' })).toHaveCount(2);
});

test('resident sees only their own dues and history', async ({ page }) => {
  await signIn(page, 'resident01@greenview.test');
  await expect(page.getByRole('heading', { name: 'My home' })).toBeVisible();
  await expect(page.getByText('A-101')).toBeVisible();
  await expect(page.getByText('Advance credit')).toBeVisible(); // flat A-101 paid ahead in the seed
  await page.getByRole('link', { name: 'Payment history' }).first().click();
  const rows = page.locator('table tbody tr');
  await expect(rows.first()).toBeVisible();
  for (const text of await rows.allInnerTexts()) expect(text).toContain('A-101');
  await expect(page.getByRole('link', { name: 'Dashboard' })).toHaveCount(0);
});
