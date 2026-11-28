import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { QueryClientProvider } from '@tanstack/react-query';
import i18n, { takePreLoginChoice } from '../../i18n';
import { AuthProvider } from '../../auth/AuthContext';
import { AppRoutes, createQueryClient } from '../../App';

function jsonResponse(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

const me = (roles: string[]) => ({
  id: 'u1', fullName: 'Demo User', email: 'u@x.test', mobile: null, locale: 'en-IN', superAdmin: false,
  memberships: [{ apartmentId: 'apt-1', apartmentName: 'Green View', apartmentCode: 'GV', apartmentStatus: 'ACTIVE', roles,
    flats: roles.includes('RESIDENT') ? [{ flatId: 'f1', label: 'A-101' }] : [] }],
});

const snapshot = {
  reportVersion: 'statement-v1', period: '2026-10-01', periodEnd: '2026-10-31', generatedAt: '2026-11-02T05:00:00Z', currency: 'INR',
  societyName: 'Green View',
  accounts: [{ id: 'a1', name: 'SB', type: 'BANK', opening: '65000.00', inflows: '110000.00', outflows: '87500.00', closing: '87500.00' }],
  totals: { opening: '65000.00', collections: '110000.00', expensesPaid: '87500.00', gatewayFees: '0.00', internalNet: '0.00', closing: '87500.00' },
  categories: [{ code: 'WATER_TANKER', labelEn: 'Water tanker', labelTe: 'నీటి ట్యాంకర్', amount: '28000.00' }],
  expenses: [{ id: 'e1', number: 'EXP-000001', incurredDate: '2026-10-02', categoryCode: 'WATER_TANKER', labelEn: 'Water tanker',
    labelTe: 'నీటి ట్యాంకర్', payee: 'Demo Water', description: 'Tanker 1', amount: '2800.00', paidInPeriod: '2800.00', litres: 12000 }],
  water: { from: '2026-10-01', to: '2026-10-31', tankers: 10, litres: 120000, totalCost: '28000.00', pricePerLitre: '0.2333', suppliers: [] },
  disclosures: { asAt: '2026-11-02T05:00:00Z', pendingDues: '15000.00', approvedUnpaidExpenses: '5000.00' },
  reconciliation: { unmatchedBankLines: 0, settlementDiscrepancies: 0, paymentEventsNeedingReview: 0, pendingPaymentConfirmations: 0,
    expensesAwaitingApproval: 1 },
  warnings: ['EXPENSES_AWAITING_APPROVAL'],
};

function renderAt(path: string) {
  return render(
    <QueryClientProvider client={createQueryClient()}>
      <MemoryRouter initialEntries={[path]}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('expenses and statements screens', () => {
  let fetchMock: ReturnType<typeof vi.fn>;

  beforeEach(async () => {
    takePreLoginChoice();
    await i18n.changeLanguage('en-IN');
    fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  function serve(roles: string[], routes: Record<string, (init?: RequestInit) => Response>) {
    fetchMock.mockImplementation((url: string, init?: RequestInit) => {
      if (url === '/api/v1/auth/refresh') return Promise.resolve(jsonResponse(200, { accessToken: 'tok' }));
      if (url === '/api/v1/me') return Promise.resolve(jsonResponse(200, me(roles)));
      const path = url.replace('/api/v1/apartments/apt-1', '').split('?')[0];
      const handler = routes[`${init?.method ?? 'GET'} ${path}`];
      return handler ? Promise.resolve(handler(init)) : Promise.reject(new Error('unexpected ' + (init?.method ?? 'GET') + ' ' + url));
    });
  }

  it('asks for tanker litres only for water categories and sends them with the draft', async () => {
    const posted: unknown[] = [];
    serve(['TREASURER'], {
      'GET /expenses': () => jsonResponse(200, { items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 }),
      'GET /expense-categories': () => jsonResponse(200, [
        { id: 'c-water', code: 'WATER_TANKER', labelEn: 'Water tanker', labelTe: 'నీటి ట్యాంకర్', water: true, active: true, version: 0 },
        { id: 'c-rep', code: 'REPAIRS', labelEn: 'Repairs', labelTe: 'మరమ్మతులు', water: false, active: true, version: 0 }]),
      'GET /vendors': () => jsonResponse(200, [{ id: 'v1', name: 'Demo Water', contact: null, active: true, version: 0 }]),
      'POST /expenses': (init) => {
        posted.push(JSON.parse(String(init?.body)));
        return jsonResponse(201, { id: 'e1' });
      },
      'GET /expenses/e1': () => jsonResponse(404, { code: 'EXPENSE_NOT_FOUND' }),
    });
    renderAt('/s/apt-1/admin/expenses');
    await userEvent.click(await screen.findByRole('button', { name: 'New expense' }));
    const category = await screen.findByLabelText('Category');
    await screen.findByRole('option', { name: 'Water tanker' });
    await userEvent.selectOptions(category, 'c-rep');
    expect(screen.queryByLabelText('Litres')).not.toBeInTheDocument();
    await userEvent.selectOptions(category, 'c-water');
    expect(screen.getByLabelText('Litres')).toBeInTheDocument();
    await userEvent.selectOptions(screen.getByLabelText('Tanker supplier'), 'v1');
    await userEvent.type(screen.getByLabelText('Amount (₹)'), '2800');
    await userEvent.type(screen.getByLabelText('Description'), 'Tanker 1');
    await userEvent.type(screen.getByLabelText('Litres'), '12000');
    await userEvent.click(screen.getByRole('button', { name: 'Save draft' }));
    expect(posted).toHaveLength(1);
    expect(posted[0]).toMatchObject({ categoryId: 'c-water', vendorId: 'v1', amount: '2800', tanker: { litres: 12000 } });
  });

  it('locking with open items asks for confirmation, then locks with acknowledgeWarnings', async () => {
    const lockBodies: unknown[] = [];
    serve(['TREASURER'], {
      'GET /statements': () => jsonResponse(200, []),
      'POST /statements/preview': () => jsonResponse(200, snapshot),
      'POST /statements': (init) => {
        const body = JSON.parse(String(init?.body));
        lockBodies.push(body);
        if (!body.acknowledgeWarnings) {
          return jsonResponse(422, { code: 'STATEMENT_HAS_WARNINGS', detail: 'x', errors: [] });
        }
        return jsonResponse(201, { statement: { id: 's1', period: '2026-10-01', version: 1, status: 'LOCKED', closingTotal: '87500.00',
          lockedAt: '2026-11-02T05:00:00Z', publishedAt: null, reopenedAt: null, reopenReason: null }, snapshot });
      },
      'GET /statements/s1': () => jsonResponse(200, { statement: { id: 's1', period: '2026-10-01', version: 1, status: 'LOCKED',
        closingTotal: '87500.00', lockedAt: '2026-11-02T05:00:00Z', publishedAt: null, reopenedAt: null, reopenReason: null }, snapshot }),
      'GET /statements/s1/attachments': () => jsonResponse(200, {}),
    });
    renderAt('/s/apt-1/statements');
    await userEvent.click(await screen.findByRole('button', { name: 'Preview' }));
    const closing = (await screen.findAllByText('Closing balance'))[0].closest('dl') as HTMLElement;
    expect(within(closing).getAllByText('₹87,500.00').length).toBeGreaterThan(0);
    expect(screen.getByText('Expenses awaiting approval')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Lock this month' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Lock anyway' }));
    expect(lockBodies).toEqual([{ period: expect.any(String), acknowledgeWarnings: false }, { period: expect.any(String), acknowledgeWarnings: true }]);
    expect(await screen.findByText(/version 1/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Publish to residents' })).not.toBeInTheDocument(); // treasurer cannot publish
  });
});
