import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';

// Spec §3/§11 (M5 exit gate): automated axe checks (WCAG 2.1 A + AA rules) on every primary screen
// and the main supporting pages, at a 360px viewport, in English and Telugu. Read-only.
const PASSWORD = process.env.DEMO_PASSWORD ?? 'Demo@12345';

async function signIn(page: Page, email: string) {
  await page.goto('/login');
  await page.getByLabel(/Language|భాష/).selectOption('en-IN');
  await page.getByLabel('Email or mobile number').fill(email);
  await page.getByLabel('Password').fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.locator('main h1').first()).toBeVisible();
}

async function audit(page: Page, label: string) {
  await expect(page.locator('main h1, .auth-card h1').first()).toBeVisible();
  // wait until every query has rendered (the Loading component is p.state[role=status])
  await expect(page.locator('p.state[role="status"]')).toHaveCount(0, { timeout: 15_000 });
  const result = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze();
  const summary = result.violations.map((v) => `${v.id} [${v.impact}] ${v.nodes.length}× ${v.nodes[0]?.target.join(' ')}`);
  expect(summary, `axe violations on ${label}`).toEqual([]);
}

async function societyBase(page: Page): Promise<string> {
  const m = /\/s\/[0-9a-f-]{36}/.exec(page.url());
  if (!m) throw new Error('not inside a society: ' + page.url());
  return m[0];
}

test.beforeEach(async ({}, info) => {
  test.skip(info.project.name !== 'mobile-360', 'accessibility audit runs at 360px');
  test.setTimeout(240_000); // each test audits many pages
});

test('login and password pages', async ({ page }) => {
  await page.goto('/login');
  await audit(page, 'login');
  await page.getByLabel(/Language|భాష/).selectOption('te-IN');
  await audit(page, 'login (te-IN)');
  await page.getByLabel(/Language|భాష/).selectOption('en-IN');
  await page.goto('/forgot-password');
  await audit(page, 'forgot password');
});

test('resident screens (2, 3, 4, 5, 6, 10 and supporting pages)', async ({ page }) => {
  await signIn(page, 'resident01@greenview.test');
  const base = await societyBase(page);
  for (const [path, label] of [
    ['/resident/home', 'resident home (2)'],
    ['/resident/pay', 'pay (3)'],
    ['/resident/payments', 'payment history (4)'],
    ['/resident/expenses', 'society expenses (5)'],
    ['/water', 'water (6)'],
    ['/statements', 'statements (10)'],
    ['/notices', 'notices'],
    ['/profile', 'profile'],
  ]) {
    await page.goto(base + path);
    await audit(page, label);
  }
  // Telugu rendering of the home screen
  await page.goto(base + '/resident/home');
  await page.getByLabel('Language').first().selectOption('te-IN');
  await expect(page.getByRole('heading', { name: 'నా ఇల్లు' })).toBeVisible();
  await audit(page, 'resident home (te-IN)');
  await page.getByLabel('భాష').first().selectOption('en-IN');
});

test('staff screens (7, 8, 9, 10 and supporting pages)', async ({ page }) => {
  await signIn(page, 'admin@greenview.test');
  const base = await societyBase(page);
  for (const [path, label] of [
    ['/admin/dashboard', 'dashboard (7)'],
    ['/admin/dues', 'dues (8)'],
    ['/admin/expenses', 'expenses (9)'],
    ['/statements', 'statements (10)'],
    ['/admin/payments', 'payments register'],
    ['/admin/invoices', 'invoices'],
    ['/admin/accounts', 'bank & cash'],
    ['/admin/reconciliation', 'reconciliation'],
    ['/admin/billing', 'billing settings'],
    ['/notices', 'notices (staff)'],
    ['/admin/flats', 'flats'],
    ['/admin/members', 'members'],
    ['/admin/import', 'import'],
    ['/admin/audit', 'audit log'],
    ['/settings', 'settings'],
  ]) {
    await page.goto(base + path);
    await audit(page, label);
  }
  // an open form: new expense with tanker fields
  await page.goto(base + '/admin/expenses');
  await page.getByRole('button', { name: 'New expense' }).click();
  await page.getByLabel('Category').selectOption({ label: 'Water tanker' });
  await audit(page, 'expense form (tanker)');
});
