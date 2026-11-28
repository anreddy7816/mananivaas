import { expect, request as pwRequest, test, type APIRequestContext, type Browser, type Page } from '@playwright/test';

/**
 * Spec §10 acceptance scenario on a brand-new society (fictional data, unique per run):
 * admin imports 50 flats, issues 50 invoices, a resident pays via the mock gateway and a reload shows the
 * receipt, the treasurer records a water tanker, the admin publishes the month's statement, and the
 * resident sees the approved totals in English and Telugu.
 *
 * Invitation links are read through the dev-only mailbox (platform super admin, profile `dev`), the local
 * stand-in for the Mailpit catcher used in Docker Compose. Setup that is not part of the scenario
 * (accounts, billing rule, gateway link, approval) goes through the API; the scenario steps use the UI.
 */
const API = process.env.E2E_API_URL ?? 'http://localhost:8080';
const PLATFORM_PASSWORD = process.env.DEMO_PASSWORD ?? 'Demo@12345';
const NEW_PASSWORD = 'Scenario-Pass-2026';
const RUN = Date.now().toString(36);

function iso(d: Date) {
  return d.toISOString().slice(0, 10);
}
const now = new Date();
const PREV = iso(new Date(Date.UTC(now.getUTCFullYear(), now.getUTCMonth() - 1, 1)));
const prevDay = (day: number) => PREV.slice(0, 8) + String(day).padStart(2, '0');

async function login(api: APIRequestContext, identifier: string, password: string): Promise<string> {
  const r = await api.post('/api/v1/auth/login', { data: { identifier, password } });
  expect(r.ok(), await r.text()).toBeTruthy();
  return (await r.json()).accessToken;
}

async function inviteLink(api: APIRequestContext, platformToken: string, email: string): Promise<string> {
  for (let i = 0; i < 20; i++) {
    const r = await api.get(`/api/v1/dev/mailbox?to=${encodeURIComponent(email)}`, { headers: { Authorization: `Bearer ${platformToken}` } });
    expect(r.ok(), await r.text()).toBeTruthy();
    const msgs = (await r.json()) as { template: string; params: Record<string, string> }[];
    const invite = msgs.find((m) => m.template === 'INVITATION');
    if (invite) return invite.params.link;
    await new Promise((res) => setTimeout(res, 250)); // invitations are sent after commit
  }
  throw new Error('no invitation for ' + email);
}

async function acceptInvite(page: Page, link: string) {
  await page.goto(link);
  await page.getByLabel('New password', { exact: true }).fill(NEW_PASSWORD);
  await page.getByLabel('Confirm new password').fill(NEW_PASSWORD);
  await page.getByRole('button', { name: 'Activate account' }).click();
  await expect(page.locator('main h1').first()).toBeVisible();
}

async function newPage(browser: Browser): Promise<Page> {
  const ctx = await browser.newContext({ viewport: { width: 360, height: 740 } });
  return ctx.newPage();
}

test.describe.configure({ mode: 'serial' });

test('spec §10: import 50 flats → invoices → mock payment + receipt → tanker → published statement in two languages', async ({ browser }, info) => {
  test.skip(info.project.name !== 'mobile-360', 'one full run is enough (360px)');
  test.setTimeout(300_000);
  const api = await pwRequest.newContext({ baseURL: API });
  const platform = await login(api, 'platform@myapartment.test', PLATFORM_PASSWORD);
  const adminEmail = `admin-${RUN}@scenario.test`;
  const residentEmail = `r1-${RUN}@scenario.test`;
  const treasurerEmail = `treasurer-${RUN}@scenario.test`;

  // 0. Platform admin onboards a new society; its administrator activates the invitation.
  const created = await api.post('/api/v1/platform/apartments', {
    headers: { Authorization: `Bearer ${platform}` },
    data: { name: `Scenario Residency ${RUN}`, code: `SCN-${RUN}`.slice(0, 40), adminFullName: 'Scenario Admin', adminEmail },
  });
  expect(created.ok(), await created.text()).toBeTruthy();
  const apartmentId = (await created.json()).id as string;
  const admin = await newPage(browser);
  await acceptInvite(admin, await inviteLink(api, platform, adminEmail));
  const base = `/s/${apartmentId}`;

  // 1. Admin imports 50 flats with their billing-responsible members (UI, preview then commit).
  const rows = ['block,flat_code,area_sqft,member_name,member_email,member_mobile,relationship,billing_responsible,occupancy_start,opening_arrears,arrears_as_of'];
  for (let i = 1; i <= 50; i++) {
    rows.push(`A,${100 + i},1200,Scenario Resident ${i},r${i}-${RUN}@scenario.test,,OWNER,yes,2026-01-01,,`);
  }
  await admin.goto(base + '/admin/import');
  await admin.getByLabel('File').setInputFiles({ name: 'flats.csv', mimeType: 'text/csv', buffer: Buffer.from(rows.join('\n')) });
  await admin.getByRole('button', { name: 'Preview' }).click();
  await admin.getByRole('button', { name: 'Import 50 flats' }).click();
  await expect(admin.getByText(/Import complete: 50 flats, 50 invitations/)).toBeVisible();

  // Setup through the API: bank opening balance, clearing account, mock gateway, ₹2,500 monthly rule.
  const adminToken = await login(api, adminEmail, NEW_PASSWORD);
  const auth = { Authorization: `Bearer ${adminToken}` };
  const post = async (path: string, data: unknown) => {
    const r = await api.post(`/api/v1/apartments/${apartmentId}${path}`, { headers: auth, data });
    expect(r.ok(), `${path}: ${await r.text()}`).toBeTruthy();
    return r.json();
  };
  const bank = await post('/accounts', { name: 'Society SB', type: 'BANK', openingDate: prevDay(1), openingBalance: '65000.00' });
  const clearing = await post('/accounts', { name: 'Gateway clearing', type: 'CLEARING', openingDate: prevDay(1), openingBalance: '0.00' });
  await post('/gateway-accounts', { provider: 'MOCK', clearingAccountId: clearing.id, settlementAccountId: bank.id });
  await post('/billing-rules', { calculation: 'FIXED', amount: '2500.00', dueDay: 10, effectiveFrom: PREV });

  // 2. Admin issues 50 invoices for last month (UI: preview, then generate).
  await admin.goto(base + '/admin/dues');
  await admin.getByLabel('Month').selectOption(PREV);
  await admin.getByRole('button', { name: 'Preview' }).click();
  await admin.getByRole('button', { name: 'Generate 50 invoices' }).click();
  await expect(admin.getByText(/50 invoices generated/)).toBeVisible();

  // 3. A resident activates, pays via the mock gateway; only the verified webhook marks it paid; reload shows the receipt.
  const resident = await newPage(browser);
  await acceptInvite(resident, await inviteLink(api, platform, residentEmail));
  await resident.goto(base + '/resident/home');
  await resident.getByRole('link', { name: 'Pay now' }).click();
  await expect(resident.getByText('Payable for selected bills')).toBeVisible();
  await resident.getByRole('button', { name: /Continue to secure payment/ }).click();
  await resident.getByRole('button', { name: 'Simulate successful payment' }).click();
  await expect(resident.getByText('Payment received')).toBeVisible({ timeout: 15_000 });
  await resident.reload();
  await expect(resident.getByText('Payment received')).toBeVisible();
  await expect(resident.getByRole('button', { name: /Download receipt RCP-000001/ })).toBeVisible();

  // 4. The treasurer records a water tanker delivered last month (UI); the admin approves; the treasurer pays it.
  const t = await post('/members', { fullName: 'Scenario Treasurer', email: treasurerEmail, role: 'TREASURER' });
  expect(t).toBeTruthy();
  const treasurer = await newPage(browser);
  await acceptInvite(treasurer, await inviteLink(api, platform, treasurerEmail));
  await treasurer.goto(base + '/admin/expenses');
  await treasurer.getByRole('button', { name: 'New expense' }).click();
  await treasurer.getByLabel('Category').selectOption({ label: 'Water tanker' });
  await treasurer.getByLabel('New vendor name').fill('Scenario Water Suppliers');
  await treasurer.getByRole('button', { name: 'Add vendor' }).click();
  await expect(treasurer.getByLabel('Tanker supplier')).not.toHaveValue('');
  await treasurer.getByLabel('Date', { exact: true }).fill(prevDay(10));
  await treasurer.getByLabel('Amount (₹)').fill('2800');
  await treasurer.getByLabel('Description').fill('Tanker 12,000 L');
  await treasurer.getByLabel('Litres').fill('12000');
  await treasurer.getByRole('button', { name: 'Save draft' }).click();
  await treasurer.getByRole('button', { name: 'Submit for approval' }).click();
  await expect(treasurer.locator('.panel .badge', { hasText: 'Awaiting approval' })).toBeVisible();
  const list = await api.get(`/api/v1/apartments/${apartmentId}/expenses`, { headers: auth });
  const expenseId = (await list.json()).items[0].id as string;
  await post(`/expenses/${expenseId}/approve`, {});
  await treasurer.reload();
  await treasurer.getByRole('row', { name: /Tanker 12,000 L/ }).getByRole('button').click();
  await treasurer.getByLabel('Paid on').fill(prevDay(11));
  await treasurer.getByLabel(/Reference/).fill(`UTR${RUN}`);
  await treasurer.getByRole('button', { name: 'Record payment' }).click();
  await expect(treasurer.locator('.panel .badge', { hasText: /^Paid$/ })).toBeVisible();

  // 5. The admin previews, locks and publishes last month's statement (UI).
  await admin.goto(base + '/statements');
  await admin.getByLabel('Month').fill(PREV.slice(0, 7));
  await admin.getByRole('button', { name: 'Preview' }).click();
  await expect(admin.getByText('Preview only — nothing is saved until you lock it.')).toBeVisible();
  await admin.getByRole('button', { name: 'Lock this month' }).click();
  const anyway = admin.getByRole('button', { name: 'Lock anyway' });
  if (await anyway.isVisible({ timeout: 2000 }).catch(() => false)) {
    await anyway.click();
  }
  await admin.getByRole('button', { name: 'Publish to residents' }).click();
  await expect(admin.locator('.panel .badge', { hasText: 'Published' })).toBeVisible();

  // 6. The resident sees the approved totals, in English and in Telugu.
  await resident.goto(base + '/resident/expenses');
  await expect(resident.getByRole('heading', { name: 'Society expenses' })).toBeVisible();
  await expect(resident.getByRole('cell', { name: 'Water tanker' }).first()).toBeVisible();
  await expect(resident.getByRole('cell', { name: '₹2,800.00' }).first()).toBeVisible();
  await resident.getByLabel('Language').first().selectOption('te-IN');
  await expect(resident.getByRole('heading', { name: 'సొసైటీ ఖర్చులు' })).toBeVisible();
  await expect(resident.getByRole('cell', { name: 'నీటి ట్యాంకర్' }).first()).toBeVisible();
  await expect(resident.getByText('ముగింపు నిల్వ').first()).toBeVisible();
  await api.dispose();
});
