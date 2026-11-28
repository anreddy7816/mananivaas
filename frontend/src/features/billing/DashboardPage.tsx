import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { Dashboard } from '../../api/types';
import { ErrorMessage, Loading } from '../../components/common';
import { formatPeriod, isZero, Money, periodStart, todayIst, useApiBase } from './shared';

/**
 * Screen 7 (/admin/dashboard). Every figure comes from the server, computed from invoices, payments and
 * the cashbook; nothing is cached, estimated or invented on the client (spec §3, §5).
 */
export function DashboardPage() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const current = periodStart(todayIst());
  const [period, setPeriod] = useState(current);

  const q = useQuery({
    queryKey: ['dashboard', apartmentId, period],
    queryFn: () => api<Dashboard>(`${base}/dashboard?period=${period}`),
  });
  const d = q.data;

  return (
    <section>
      <div className="page-head">
        <h1>{t('dashboard.title')}</h1>
        <div className="period-nav" role="group" aria-label={t('dashboard.period')}>
          <button type="button" className="btn btn-secondary" onClick={() => setPeriod(periodStart(period, -1))}>
            {t('app.previous')}
          </button>
          <strong aria-live="polite">{formatPeriod(period, i18n.language)}</strong>
          <button type="button" className="btn btn-secondary" disabled={period >= current}
                  onClick={() => setPeriod(periodStart(period, 1))}>
            {t('app.next')}
          </button>
        </div>
      </div>

      {q.isLoading && <Loading />}
      <ErrorMessage error={q.error} onRetry={() => q.refetch()} />
      {d && (
        <>
          {d.pendingConfirmations > 0 && (
            <div className="alert alert-warn" role="status">
              <p>{t('dashboard.pendingAlert', { count: d.pendingConfirmations })} <Money value={d.pendingAmount} /></p>
              <Link to={`/s/${apartmentId}/admin/payments?status=PENDING_CONFIRMATION`}>{t('dashboard.reviewPending')}</Link>
            </div>
          )}
          {d.expensesAwaitingApproval > 0 && (
            <div className="alert alert-warn" role="status">
              <p>{t('dashboard.expenseApprovals', { count: d.expensesAwaitingApproval })}</p>
              <Link to={`/s/${apartmentId}/admin/expenses`}>{t('dashboard.reviewExpenses')}</Link>
            </div>
          )}
          {reconCount(d) > 0 && (
            <div className="alert alert-warn" role="status">
              <p>{t('dashboard.reconAlert', { count: reconCount(d) })}</p>
              <Link to={`/s/${apartmentId}/admin/reconciliation`}>{t('dashboard.reviewRecon')}</Link>
            </div>
          )}
          {d.invoicesInPeriod === 0 && (
            <div className="alert alert-info">
              <p>{t('dashboard.noInvoices')}</p>
              <Link to={`/s/${apartmentId}/admin/dues`}>{t('dashboard.generateLink')}</Link>
            </div>
          )}
          <dl className="kpis">
            <Kpi label={t('dashboard.billed')} value={d.billedInPeriod} note={t('dashboard.invoicesCount', { count: d.invoicesInPeriod })} />
            <Kpi label={t('dashboard.collected')} value={d.collectedAgainstPeriod} />
            <Kpi label={t('dashboard.outstandingPeriod')} value={d.outstandingInPeriod} />
            <Kpi label={t('dashboard.arrears')} value={d.arrears} />
            <Kpi label={t('dashboard.totalOutstanding')} value={d.totalOutstanding} />
            <Kpi label={t('dashboard.advanceCredit')} value={d.advanceCredit} />
            <Kpi label={t('dashboard.receipts')} value={d.receiptsInPeriod} />
            <Kpi label={t('dashboard.bank')} value={d.bankBalance} />
            <Kpi label={t('dashboard.cash')} value={d.cashBalance} />
            {!isZero(d.clearingBalance) && <Kpi label={t('dashboard.clearing')} value={d.clearingBalance} />}
            <Kpi label={t('dashboard.expensesPaid')} value={d.expensesPaidInPeriod} />
            <Kpi label={t('dashboard.unpaidCommitments')} value={d.unpaidCommitments} />
          </dl>

          <h2>{t('accounts.title')}</h2>
          {d.accounts.length === 0 ? (
            <p className="state">
              {t('dashboard.noAccounts')} <Link to={`/s/${apartmentId}/admin/accounts`}>{t('accounts.title')}</Link>
            </p>
          ) : (
            <div className="table-wrap" tabIndex={0}>
              <table>
                <thead>
                  <tr>
                    <th scope="col">{t('accounts.name')}</th>
                    <th scope="col">{t('accounts.type')}</th>
                    <th scope="col" className="num">{t('accounts.balance')}</th>
                  </tr>
                </thead>
                <tbody>
                  {d.accounts.map((a) => (
                    <tr key={a.id}>
                      <td>{a.name}</td>
                      <td>{t(`accounts.types.${a.type}`)}</td>
                      <td className="num"><Money value={a.balance} /></td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          <nav className="quick-actions" aria-label={t('dashboard.quickActions')}>
            <Link className="btn btn-primary" to={`/s/${apartmentId}/admin/dues`}>{t('dues.recordPayment')}</Link>
            <Link className="btn btn-secondary" to={`/s/${apartmentId}/admin/dues`}>{t('dues.generateTitle')}</Link>
            <Link className="btn btn-secondary" to={`/s/${apartmentId}/admin/accounts`}>{t('accounts.transfer')}</Link>
          </nav>
        </>
      )}
    </section>
  );
}

/** Count of items, not money: plain integer addition is fine here. */
function reconCount(d: Dashboard): number {
  const r = d.reconciliation;
  return r.unmatchedBankLines + r.settlementDiscrepancies + r.paymentEventsNeedingReview + r.staleOnlineOrders + r.pendingRefunds;
}

function Kpi({ label, value, note }: { label: string; value: string; note?: string }) {
  return (
    <div className="kpi">
      <dt>{label}</dt>
      <dd>
        <Money value={value} strong />
        {note && <span className="hint">{note}</span>}
      </dd>
    </div>
  );
}
