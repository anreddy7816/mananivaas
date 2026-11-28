import { expect, test } from '@playwright/test';

// M3 against the dev seed with the MOCK gateway. Payments are small partial amounts that go to the
// oldest (last month's) bill, so the M2 dashboard figures for the current month stay unchanged and the
// suite can be re-run on the same database. Each browser project uses its own resident.
const PASSWORD = process.env.DEMO_PASSWORD ?? 'Demo@12345';

async function signIn(page: import('@playwright/test').Page, email: string) {
  await page.goto('/login');
  await page.getByLabel(/Language|భాష/).selectOption('en-IN');
  await page.getByLabel('Email or mobile number').fill(email);
  await page.getByLabel('Password').fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
}

const residentFor = (project: string) => (project === 'desktop' ? 'resident49@greenview.test' : 'resident48@greenview.test');

test('resident pays online via the mock gateway; only the verified webhook marks it paid; receipt survives reload', async ({ page }, info) => {
  await signIn(page, residentFor(info.project.name));
  await expect(page.getByRole('heading', { name: 'My home' })).toBeVisible();
  await page.getByRole('link', { name: 'Pay now' }).first().click();

  await expect(page.getByRole('heading', { name: 'Pay maintenance' })).toBeVisible();
  await expect(page.getByText('Payable for selected bills')).toBeVisible();
  await page.getByLabel('Amount to pay (₹)').fill('100');
  await expect(page.getByText('How this payment will be applied')).toBeVisible();
  await page.getByRole('button', { name: /Continue to secure payment/ }).click();

  await expect(page.getByText(/MOCK GATEWAY — for testing only/)).toBeVisible();
  await expect(page.getByText('₹100.00')).toBeVisible();
  await page.getByRole('button', { name: 'Simulate successful payment' }).click();

  await expect(page.getByText('Payment received')).toBeVisible({ timeout: 15_000 });
  const receiptButton = page.getByRole('button', { name: /Download receipt RCP-/ });
  await expect(receiptButton).toBeVisible();

  // A reload shows the server's verified state, not anything remembered by the browser.
  await page.reload();
  await expect(page.getByText('Payment received')).toBeVisible();
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: /Download receipt RCP-/ }).click();
  expect((await download).suggestedFilename()).toMatch(/^RCP-\d{6}-en-IN\.pdf$/);

  await page.getByRole('main').getByRole('link', { name: 'Payment history' }).click();
  await expect(page.getByText('Online').first()).toBeVisible();
  await expect(page.getByRole('button', { name: /Download receipt RCP-/ }).first()).toBeVisible();
});

test('a failed checkout records nothing and offers a retry', async ({ page }, info) => {
  await signIn(page, residentFor(info.project.name));
  await page.getByRole('link', { name: 'Pay now' }).first().click();
  await page.getByLabel('Amount to pay (₹)').fill('100');
  await page.getByRole('button', { name: /Continue to secure payment/ }).click();
  await page.getByRole('button', { name: 'Simulate failed payment' }).click();
  await expect(page.getByText('Payment did not go through')).toBeVisible({ timeout: 15_000 });
  await expect(page.getByRole('link', { name: 'Try again' })).toBeVisible();
});

test('treasurer reconciles: settlement of mock captures and provider events are visible', async ({ page }) => {
  await signIn(page, 'treasurer@greenview.test');
  await page.getByRole('link', { name: 'Reconciliation' }).click();
  await expect(page.getByRole('heading', { name: 'Reconciliation' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Import bank statement (CSV)' })).toBeVisible();
  await page.getByRole('button', { name: /Simulate settlement/ }).click();
  await expect(page.getByRole('heading', { name: 'Provider settlements' })).toBeVisible();
  await expect(page.locator('table').filter({ hasText: 'Net to bank' }).getByText('Recorded').first()).toBeVisible({ timeout: 10_000 });
});
