import { expect, test } from '@playwright/test';

// M4 against the dev seed (DemoExpenseSeeder): last month has ₹87,500 of paid expenses including
// 10 tankers × 12,000 L × ₹2,800. Re-runnable: new expenses are small repairs dated today, and the
// statement step skips locking when last month is already locked.
const PASSWORD = process.env.DEMO_PASSWORD ?? 'Demo@12345';
test.describe.configure({ mode: 'serial' });

async function signIn(page: import('@playwright/test').Page, email: string, lang: 'en-IN' | 'te-IN' = 'en-IN') {
  await page.goto('/login');
  await page.getByLabel(/Language|భాష/).selectOption(lang);
  await page.getByLabel(/Email or mobile number|ఇమెయిల్/).fill(email);
  await page.getByLabel(/Password|పాస్‌వర్డ్/).fill(PASSWORD);
  await page.getByRole('button', { name: /Sign in|సైన్ ఇన్/ }).click();
}

test('treasurer drafts and submits an expense, admin approves, treasurer pays (maker-checker)', async ({ page, browser }, info) => {
  const description = `E2E repair ${info.project.name} ${Date.now()}`;
  await signIn(page, 'treasurer@greenview.test');
  await page.getByRole('link', { name: 'Expenses', exact: true }).click();
  await page.getByRole('button', { name: 'New expense' }).click();
  await page.getByLabel('Category').selectOption({ label: 'Repairs and maintenance' });
  await page.getByLabel('Payee').fill('E2E Plumbing (demo)');
  await page.getByLabel('Amount (₹)').fill('100');
  await page.getByLabel('Description').fill(description);
  await page.getByRole('button', { name: 'Save draft' }).click();
  await page.getByRole('button', { name: 'Submit for approval' }).click();
  await expect(page.locator('.panel .badge', { hasText: 'Awaiting approval' })).toBeVisible();

  const adminCtx = await browser.newContext({ viewport: page.viewportSize() ?? undefined });
  const admin = await adminCtx.newPage();
  await signIn(admin, 'admin@greenview.test');
  await admin.getByRole('link', { name: 'Expenses', exact: true }).click();
  await admin.getByRole('row', { name: new RegExp(description) }).getByRole('button').click();
  await admin.getByRole('button', { name: 'Approve' }).click();
  await expect(admin.locator('.panel .badge', { hasText: 'Approved' })).toBeVisible();
  await adminCtx.close();

  await page.reload();
  await page.getByRole('row', { name: new RegExp(description) }).getByRole('button').click();
  await page.getByLabel('Reference').fill(`E2EUTR${Date.now()}`);
  await page.getByRole('button', { name: 'Record payment' }).click();
  await expect(page.locator('.panel .badge', { hasText: /^Paid$/ })).toBeVisible();
});

test('water analytics show the seeded tankers with the weighted price per litre', async ({ page }) => {
  await signIn(page, 'resident01@greenview.test');
  await page.getByRole('link', { name: 'Water' }).click();
  await page.getByLabel('Period').selectOption('3');
  const kpi = (label: string) => page.locator('.kpi', { has: page.getByText(label, { exact: true }) });
  await expect(kpi('Tankers')).toContainText('10');
  await expect(kpi('Litres')).toContainText('1,20,000');
  await expect(kpi('Total cost')).toContainText('₹28,000.00');
  await expect(kpi('Weighted ₹ per litre')).toContainText('₹0.2333');
});

test('last month is locked and published; residents see the totals in English and Telugu', async ({ page, browser }) => {
  await signIn(page, 'admin@greenview.test');
  await page.getByRole('link', { name: 'Statements' }).click();
  await expect(page.getByRole('heading', { name: 'Monthly statements' })).toBeVisible();
  const lastMonth = new Intl.DateTimeFormat('en-IN', { month: 'long', year: 'numeric', timeZone: 'Asia/Kolkata' })
    .format(new Date(new Date().getFullYear(), new Date().getMonth() - 1, 15));
  const existing = page.getByRole('button', { name: new RegExp(`${lastMonth} · version`) });
  if ((await existing.count()) === 0) {
    await page.getByRole('button', { name: 'Preview' }).click();
    await expect(page.getByText('Preview only — nothing is saved until you lock it.')).toBeVisible();
    await page.getByRole('button', { name: 'Lock this month' }).click();
    const anyway = page.getByRole('button', { name: 'Lock anyway' });
    if (await anyway.isVisible({ timeout: 2000 }).catch(() => false)) {
      await anyway.click();
    }
  } else {
    await existing.first().click();
  }
  const publish = page.getByRole('button', { name: 'Publish to residents' });
  if (await publish.isVisible({ timeout: 3000 }).catch(() => false)) {
    await publish.click();
  }
  await expect(page.locator('.panel .badge', { hasText: 'Published' })).toBeVisible();

  const ctx = await browser.newContext();
  const resident = await ctx.newPage();
  await signIn(resident, 'resident01@greenview.test');
  await resident.getByRole('link', { name: 'Society expenses' }).click();
  await expect(resident.getByRole('heading', { name: 'Society expenses' })).toBeVisible();
  await expect(resident.getByText('Expenses by category')).toBeVisible();
  await expect(resident.getByRole('cell', { name: 'Water tanker' }).first()).toBeVisible();
  await expect(resident.getByRole('cell', { name: '₹28,000.00' })).toBeVisible();
  await resident.getByLabel(/Language|భాష/).first().selectOption('te-IN');
  await expect(resident.getByRole('heading', { name: 'సొసైటీ ఖర్చులు' })).toBeVisible();
  await expect(resident.getByRole('cell', { name: 'నీటి ట్యాంకర్' }).first()).toBeVisible();
  await resident.getByLabel(/Language|భాష/).first().selectOption('en-IN'); // leave the demo user in English
  await ctx.close();
});
