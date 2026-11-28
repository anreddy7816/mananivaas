import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { QueryClientProvider } from '@tanstack/react-query';
import i18n, { takePreLoginChoice } from '../../i18n';
import { AuthProvider } from '../../auth/AuthContext';
import { AppRoutes, createQueryClient } from '../../App';
import { csvHeader } from '../reconciliation/ReconciliationPage';

function jsonResponse(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

const me = {
  id: 'u1', fullName: 'Demo Resident 50', email: 'r@x.test', mobile: null, locale: 'en-IN', superAdmin: false,
  memberships: [{ apartmentId: 'apt-1', apartmentName: 'Green View', apartmentCode: 'GV', apartmentStatus: 'ACTIVE',
    roles: ['RESIDENT'], flats: [{ flatId: 'f1', label: 'B-505' }] }],
};

const invoice = (id: string, number: string, period: string, outstanding: string) => ({
  id, number, flatId: 'f1', flatLabel: 'B-505', period, type: 'MAINTENANCE', issueDate: period, dueDate: period.replace('-01', '-10'),
  total: '2500.00', adjustmentsTotal: '0.00', paidTotal: '0.00', outstanding, status: 'ISSUED',
});

const order = (status: string) => ({
  orderId: 'o1', number: 'ORD-000001', flatId: 'f1', flatLabel: 'B-505', amount: '5000.00', currency: 'INR', status,
  invoiceIds: ['i1', 'i2'], createdAt: '2026-11-28T03:00:00Z', expiresAt: '2026-11-28T03:30:00Z', paidAt: null, failureReason: null,
  checkout: status === 'CREATED' ? { provider: 'MOCK', checkoutRef: 'mock_order_1' } : null,
  payments: status === 'PAID' ? [{ paymentId: 'p1', paymentNumber: 'PAY-000099', amount: '5000.00', status: 'CONFIRMED',
    receiptId: 'r1', receiptNo: 'RCP-000042' }] : [],
});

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

describe('online payment screens', () => {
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

  function serve(routes: Record<string, (init?: RequestInit) => Response>) {
    fetchMock.mockImplementation((url: string, init?: RequestInit) => {
      if (url === '/api/v1/auth/refresh') return Promise.resolve(jsonResponse(200, { accessToken: 'tok' }));
      if (url === '/api/v1/me') return Promise.resolve(jsonResponse(200, me));
      const path = url.replace('/api/v1/apartments/apt-1', '').split('?')[0];
      const handler = routes[`${init?.method ?? 'GET'} ${path}`];
      return handler ? Promise.resolve(handler(init)) : Promise.reject(new Error('unexpected ' + (init?.method ?? 'GET') + ' ' + url));
    });
  }

  it('shows the server quote and allocation, then creates one order with an Idempotency-Key and opens checkout', async () => {
    const created: RequestInit[] = [];
    serve({
      'GET /online-payments/availability': () => jsonResponse(200, { onlinePaymentsEnabled: true, provider: 'MOCK' }),
      'GET /invoices': () => jsonResponse(200, { items: [invoice('i2', 'INV-000102', '2026-11-01', '2500.00'),
        invoice('i1', 'INV-000051', '2026-10-01', '2500.00')], page: 0, size: 50, totalElements: 2, totalPages: 1 }),
      'POST /payment-orders/quote': (init) => {
        const body = JSON.parse(String(init?.body));
        const partial = body.amount === '3000';
        return jsonResponse(200, { flatId: 'f1', payable: '5000.00', amount: partial ? '3000.00' : '5000.00',
          allocations: [{ invoiceId: 'i1', number: 'INV-000051', amount: '2500.00' },
            { invoiceId: 'i2', number: 'INV-000102', amount: partial ? '500.00' : '2500.00' }] });
      },
      'POST /payment-orders': (init) => { created.push(init!); return jsonResponse(201, order('CREATED')); },
      'GET /mock-gateway/checkout/mock_order_1': () => jsonResponse(200, { checkoutRef: 'mock_order_1', amount: '3000.00', currency: 'INR', expired: false }),
    });
    renderAt('/s/apt-1/resident/pay');
    expect(await screen.findByRole('heading', { name: 'Pay maintenance' })).toBeInTheDocument();
    expect((await screen.findAllByText('₹5,000.00')).length).toBeGreaterThan(0); // payable comes from the server quote
    await userEvent.type(screen.getByLabelText('Amount to pay (₹)'), '3000');
    expect((await screen.findAllByText('₹500.00')).length).toBeGreaterThan(0); // oldest-first allocation from the server
    await userEvent.click(screen.getByRole('button', { name: /Continue to secure payment/ }));
    expect(await screen.findByText(/MOCK GATEWAY — for testing only/)).toBeInTheDocument();
    expect(created).toHaveLength(1);
    expect(new Headers(created[0].headers).get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    expect(JSON.parse(String(created[0].body))).toMatchObject({ invoiceIds: ['i1', 'i2'], amount: '3000.00' });
  });

  it('order page says "waiting for confirmation" until the server reports PAID, then offers the receipt', async () => {
    let calls = 0;
    serve({ 'GET /payment-orders/o1': () => jsonResponse(200, order(++calls < 2 ? 'CREATED' : 'PAID')) });
    renderAt('/s/apt-1/resident/pay/orders/o1');
    expect(await screen.findByText('Waiting for confirmation')).toBeInTheDocument();
    expect(screen.queryByText(/Receipt RCP-000042/)).not.toBeInTheDocument();
    expect(await screen.findByText('Payment received', {}, { timeout: 5000 })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Download receipt RCP-000042' })).toBeInTheDocument();
  });

  it('reads CSV headers for the column mapping, including quoted names and a BOM', () => {
    expect(csvHeader('﻿Txn Date,"Narration, details",Ref No,Debit,Credit')).toEqual(['Txn Date', 'Narration, details', 'Ref No', 'Debit', 'Credit']);
    expect(csvHeader('a,"b ""q""",c')).toEqual(['a', 'b "q"', 'c']);
  });
});
