import { useEffect, useRef, useState } from 'react';
import { Link, useParams } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { PaymentOrder } from '../../api/types';
import { ErrorMessage, Loading } from '../../components/common';
import { Money, StatusBadge, useApiBase } from '../billing/shared';
import { ReceiptDownload } from './ReceiptDownload';

const POLL_MS = 2000;
const POLL_FOR_MS = 120_000;

/**
 * Pending / success / failure confirmation from the server (spec §3 screen 3, §7). Returning from
 * checkout shows "waiting for confirmation" until the provider's verified event has been processed;
 * the page polls for two minutes, then offers a manual re-check. A receipt appears only once PAID.
 */
export function OrderStatusPage() {
  const { t } = useTranslation();
  const { apartmentId, orderId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const started = useRef(Date.now());
  const [polling, setPolling] = useState(true);
  const order = useQuery({
    queryKey: ['payment-order', apartmentId, orderId],
    queryFn: () => api<PaymentOrder>(`${base}/payment-orders/${orderId}`),
    refetchInterval: (q) => (polling && q.state.data?.status === 'CREATED' ? POLL_MS : false),
  });
  const status = order.data?.status;

  useEffect(() => {
    if (!polling || status !== 'CREATED') return;
    const id = setTimeout(() => setPolling(false), Math.max(0, POLL_FOR_MS - (Date.now() - started.current)));
    return () => clearTimeout(id);
  }, [polling, status]);

  useEffect(() => {
    if (status === 'PAID') {
      for (const k of ['dues', 'invoices', 'payments']) void qc.invalidateQueries({ queryKey: [k, apartmentId] });
    }
  }, [status, apartmentId, qc]);

  const o = order.data;
  return (
    <section>
      {order.isLoading && <Loading />}
      <ErrorMessage error={order.error} onRetry={() => order.refetch()} />
      {o && (
        <>
          <div className="page-head">
            <h1>{t('order.title', { number: o.number })}</h1>
            <StatusBadge status={o.status} />
          </div>
          <dl className="kv">
            <dt>{t('pay.flat')}</dt>
            <dd>{o.flatLabel}</dd>
            <dt>{t('checkout.amount')}</dt>
            <dd><Money value={o.amount} strong /></dd>
          </dl>
          <div aria-live="polite">
            {o.status === 'CREATED' && (
              <div className="alert alert-info" role="status">
                <p><strong>{t('order.pending')}</strong></p>
                <p>{polling ? t('order.pendingHint') : t('order.stillPending')}</p>
                {!polling && (
                  <button type="button" className="btn btn-secondary" onClick={() => { started.current = Date.now(); setPolling(true); void order.refetch(); }}>
                    {t('order.checkNow')}
                  </button>
                )}
              </div>
            )}
            {o.status === 'PAID' && (
              <div className="alert alert-ok" role="status">
                <p><strong>{t('order.paid')}</strong></p>
                <p>{t('order.paidHint')}</p>
                {o.payments.filter((p) => p.receiptId).map((p) => (
                  <p key={p.paymentId}>
                    {t('order.receipt', { number: p.receiptNo })}{' '}
                    <ReceiptDownload receiptId={p.receiptId!} receiptNo={p.receiptNo!} />
                  </p>
                ))}
              </div>
            )}
            {o.status === 'FAILED' && (
              <div className="alert alert-error" role="status">
                <p><strong>{t('order.failed')}</strong></p>
                <p>{t('order.failedHint')}</p>
              </div>
            )}
            {o.status === 'EXPIRED' && (
              <div className="alert alert-warn" role="status">
                <p><strong>{t('order.expired')}</strong></p>
                <p>{t('order.expiredHint')}</p>
              </div>
            )}
          </div>
          <div className="actions">
            {(o.status === 'FAILED' || o.status === 'EXPIRED') && (
              <Link className="btn btn-primary" to={`/s/${apartmentId}/resident/pay?flat=${o.flatId}`}>{t('order.tryAgain')}</Link>
            )}
            {o.status === 'PAID' && <Link className="btn btn-primary" to={`/s/${apartmentId}/resident/payments`}>{t('resident.history')}</Link>}
            <Link className="btn btn-secondary" to={`/s/${apartmentId}/resident/home`}>{t('order.backHome')}</Link>
          </div>
        </>
      )}
    </section>
  );
}
