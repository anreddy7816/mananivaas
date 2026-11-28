import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { QueryClientProvider } from '@tanstack/react-query';
import '../../i18n';
import i18n, { loadLocale, takePreLoginChoice } from '../../i18n';
import { AuthProvider } from '../../auth/AuthContext';
import { AppRoutes, createQueryClient } from '../../App';
import { ApiError } from '../../api/client';
import { ErrorMessage } from '../../components/common';
import { isZero, MONEY_PATTERN, periodStart, SIGNED_MONEY_PATTERN } from './shared';

function jsonResponse(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

const me = (roles: string[]) => ({
  id: 'u1', fullName: 'Demo Treasurer', email: 't@x.test', mobile: null, locale: 'en-IN', superAdmin: false,
  memberships: [{ apartmentId: 'apt-1', apartmentName: 'Green View', apartmentCode: 'GV', apartmentStatus: 'ACTIVE',
    roles, flats: roles.includes('RESIDENT') ? [{ flatId: 'f1', label: 'A-101' }] : [] }],
});

const dashboard = {
  period: '2026-11-01', flats: 50, invoicesInPeriod: 50, billedInPeriod: '125000.00', collectedAgainstPeriod: '110000.00',
  outstandingInPeriod: '15000.00', arrears: '7500.00', totalOutstanding: '22500.00', advanceCredit: '5000.00',
  receiptsInPeriod: '115000.00', pendingConfirmations: 2, pendingAmount: '7500.00', cashBalance: '14500.00',
  bankBalance: '285000.00', clearingBalance: '0.00',
  reconciliation: { unmatchedBankLines: 2, settlementDiscrepancies: 0, paymentEventsNeedingReview: 1, staleOnlineOrders: 0, pendingRefunds: 0 },
  expensesPaidInPeriod: '87500.00', unpaidCommitments: '6500.00', expensesAwaitingApproval: 1,
  accounts: [{ id: 'acc-bank', name: 'SB account', type: 'BANK', balance: '285000.00' }],
};

const dues = {
  currentPeriod: '2026-11-01', totalOutstanding: '2500.00', flatsWithDues: 1, overdueFlats: 0,
  page: { page: 0, size: 25, totalElements: 1, totalPages: 1, items: [{
    flatId: 'f1', flatLabel: 'A-101', responsibleName: 'Demo Resident', currentDue: '2500.00', arrears: '0.00',
    outstanding: '2500.00', advanceCredit: '0.00', oldestDueDate: '2026-11-10', ageDays: null, status: 'DUE' }] },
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

describe('money and period helpers', () => {
  it('accepts only positive rupee amounts with at most two decimals', () => {
    for (const ok of ['2500', '2500.5', '2500.00', '0.01', '125000']) expect(MONEY_PATTERN.test(ok), ok).toBe(true);
    for (const bad of ['0', '0.00', '-1', '1.234', '1e3', 'abc', '', ' 5']) expect(MONEY_PATTERN.test(bad), bad).toBe(false);
    expect(SIGNED_MONEY_PATTERN.test('-500.00')).toBe(true);
    expect(SIGNED_MONEY_PATTERN.test('-0')).toBe(false);
  });

  it('detects zero without converting to a float', () => {
    expect(isZero('0.00')).toBe(true);
    expect(isZero('-0.00')).toBe(true);
    expect(isZero('0.01')).toBe(false);
    expect(isZero('100000000000000000.00')).toBe(false);
  });

  it('computes month starts across year boundaries', () => {
    expect(periodStart('2026-01-15', -1)).toBe('2025-12-01');
    expect(periodStart('2026-12-31', 1)).toBe('2027-01-01');
    expect(periodStart('2026-11-28')).toBe('2026-11-01');
  });
});

describe('billing screens', () => {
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

  it('lands staff on the dashboard and shows server figures with Indian grouping', async () => {
    serve(['TREASURER'], { 'GET /dashboard': () => jsonResponse(200, dashboard) });
    renderAt('/s/apt-1');
    expect(await screen.findByRole('heading', { name: 'Dashboard' })).toBeInTheDocument();
    const billed = (await screen.findByText('Billed this month')).closest('.kpi') as HTMLElement;
    expect(within(billed).getByText('₹1,25,000.00')).toBeInTheDocument();
    expect(screen.getByText(/2 payments are waiting for confirmation/)).toBeInTheDocument();
    expect(screen.getByText('3 item(s) need reconciliation attention')).toBeInTheDocument();
    expect(screen.getByText('1 expense(s) awaiting approval')).toBeInTheDocument();
    expect(screen.getAllByText('₹87,500.00').length).toBeGreaterThan(0);
    expect(screen.getAllByText('₹2,85,000.00').length).toBeGreaterThan(0);
  });

  it('shows the server allocation preview and reuses one Idempotency-Key when a save is retried', async () => {
    const keys: (string | null)[] = [];
    let attempts = 0;
    serve(['TREASURER'], {
      'GET /dues': () => jsonResponse(200, dues),
      'GET /accounts': () => jsonResponse(200, [{ id: 'acc-bank', name: 'SB account', type: 'BANK', maskedDetails: 'XXXX4321',
        openingDate: '2026-01-01', openingBalance: '0.00', balance: '0.00', active: true }]),
      'POST /payments/allocation-preview': () => jsonResponse(200, { flatId: 'f1', amount: '3000', allocated: '2500.00', advance: '500.00',
        allocations: [{ invoiceId: 'i1', number: 'INV-000001', amount: '2500.00' }] }),
      'POST /payments/manual': (init) => {
        keys.push(new Headers(init?.headers).get('Idempotency-Key'));
        attempts++;
        if (attempts === 1) return jsonResponse(409, { code: 'DUPLICATE_REFERENCE', detail: 'dup', errors: [] });
        return jsonResponse(201, { id: 'p1', number: 'PAY-000001', flatId: 'f1', flatLabel: 'A-101', amount: '3000.00', currency: 'INR',
          method: 'UPI', status: 'PENDING_CONFIRMATION', reference: 'UTR1', paidOn: '2026-11-05', accountId: 'acc-bank',
          evidenceNote: null, unallocatedAmount: '500.00', confirmedAt: null, rejectionReason: null, allocations: [] });
      },
    });
    renderAt('/s/apt-1/admin/dues');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Record payment' }));
    await user.type(screen.getByLabelText('Amount (₹)'), '3000');
    await user.type(screen.getByLabelText('Reference (UPI ref / UTR / cheque no.)'), 'UTR1');
    expect(await screen.findByText(/INV-000001/)).toBeInTheDocument();
    expect(screen.getByText('₹500.00')).toBeInTheDocument(); // advance, as computed by the server

    await user.click(screen.getByRole('button', { name: 'Save payment' }));
    expect(await screen.findByText('A payment with this reference has already been recorded.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Save payment' }));
    expect(await screen.findByText(/Payment PAY-000001 saved/)).toBeInTheDocument();
    expect(keys).toHaveLength(2);
    expect(keys[0]).toBeTruthy();
    expect(keys[1]).toBe(keys[0]);
  });

  it('shows a resident their flat even before dues load, then the amount to pay', async () => {
    serve(['RESIDENT'], { 'GET /dues': () => jsonResponse(200, dues) });
    renderAt('/s/apt-1');
    expect(await screen.findByRole('heading', { name: 'My home' })).toBeInTheDocument();
    expect(screen.getByText('A-101')).toBeInTheDocument();
    expect(await screen.findByText('₹2,500.00', { selector: '.money-strong' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Dashboard' })).toBeNull();
  });
});

describe('ErrorMessage', () => {
  it('translates stable error codes and keeps the support reference', async () => {
    await loadLocale('te-IN'); // Telugu is loaded on demand, as in the app
    await i18n.changeLanguage('te-IN');
    render(<ErrorMessage error={new ApiError(422, 'SELF_CONFIRMATION_NOT_ALLOWED', 'English detail', [], 'cid-1')} />);
    expect(screen.getByText(/మరో కోశాధికారి/)).toBeInTheDocument();
    expect(screen.getByText(/cid-1/)).toBeInTheDocument();
    await i18n.changeLanguage('en-IN');
  });
});
