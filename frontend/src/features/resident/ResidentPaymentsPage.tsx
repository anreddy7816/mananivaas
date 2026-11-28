import { useState } from 'react';
import { useParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { InvoiceSummary, Page, Payment } from '../../api/types';
import { Empty, ErrorMessage, Loading, Pager } from '../../components/common';
import { formatDate } from '../../lib/format';
import { InvoiceTable } from '../billing/InvoicesPage';
import { isZero, Money, StatusBadge, useApiBase } from '../billing/shared';
import { ReceiptDownload } from '../payments/ReceiptDownload';

/** Screen 4 (/resident/payments): the resident's own invoices and payments (server-filtered to own flats). */
export function ResidentPaymentsPage() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const [invPage, setInvPage] = useState(0);
  const [payPage, setPayPage] = useState(0);
  const invoices = useQuery({
    queryKey: ['invoices', apartmentId, 'own', invPage],
    queryFn: () => api<Page<InvoiceSummary>>(`${base}/invoices?page=${invPage}&size=12`),
  });
  const payments = useQuery({
    queryKey: ['payments', apartmentId, 'own', payPage],
    queryFn: () => api<Page<Payment>>(`${base}/payments?page=${payPage}&size=12`),
  });

  return (
    <section>
      <h1>{t('resident.history')}</h1>
      <h2>{t('invoices.title')}</h2>
      {invoices.isLoading && <Loading />}
      <ErrorMessage error={invoices.error} onRetry={() => invoices.refetch()} />
      {invoices.data && invoices.data.items.length === 0 && <Empty />}
      {invoices.data && invoices.data.items.length > 0 && (
        <>
          <InvoiceTable items={invoices.data.items} detailBase={`/s/${apartmentId}/resident/invoices`} />
          <Pager page={invoices.data.page} totalPages={invoices.data.totalPages} onPage={setInvPage} />
        </>
      )}

      <h2>{t('payments.title')}</h2>
      {payments.isLoading && <Loading />}
      <ErrorMessage error={payments.error} onRetry={() => payments.refetch()} />
      {payments.data && payments.data.items.length === 0 && <Empty />}
      {payments.data && payments.data.items.length > 0 && (
        <>
          <ul className="card-list">
            {payments.data.items.map((p) => (
              <li key={p.id} className="card">
                <div className="card-head">
                  <strong>{p.number}</strong>
                  <StatusBadge status={p.status} />
                </div>
                <p>
                  {p.flatLabel} · {formatDate(p.paidOn, i18n.language)} · {t(`payments.methods.${p.method}`)} · <Money value={p.amount} strong />
                </p>
                {p.status === 'PENDING_CONFIRMATION' && <p className="hint">{t('resident.pendingHint')}</p>}
                {p.status === 'REVERSED' && <p className="hint">{t('resident.reversedHint')} {p.rejectionReason}</p>}
                {!isZero(p.refundedAmount) && <p className="hint">{t('resident.refundedHint')} <Money value={p.refundedAmount} /></p>}
                {p.receipt && (
                  <p>
                    {t('payments.receipt')} {p.receipt.receiptNo} <StatusBadge status={p.receipt.status} />{' '}
                    <ReceiptDownload receiptId={p.receipt.id} receiptNo={p.receipt.receiptNo} />
                  </p>
                )}
              </li>
            ))}
          </ul>
          <Pager page={payments.data.page} totalPages={payments.data.totalPages} onPage={setPayPage} />
        </>
      )}
    </section>
  );
}
