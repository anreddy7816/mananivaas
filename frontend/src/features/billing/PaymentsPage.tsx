import { useState, type FormEvent } from 'react';
import { useParams, useSearchParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { Page, Payment, PaymentStatus } from '../../api/types';
import { Empty, ErrorMessage, Field, Loading, Pager, SelectField } from '../../components/common';
import { isAdmin, useMembership } from '../../components/Layout';
import { formatDate } from '../../lib/format';
import { isZero, Money, MONEY_PATTERN, StatusBadge, useApiBase, useIdempotencyKey } from './shared';
import { ReceiptDownload } from '../payments/ReceiptDownload';

const STATUSES: PaymentStatus[] = ['PENDING_CONFIRMATION', 'CONFIRMED', 'REJECTED', 'REVERSED', 'PARTIALLY_REFUNDED', 'REFUNDED'];

/** Payments register for staff: confirm or reject pending entries; administrators can reverse confirmed ones. */
export function PaymentsPage() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const membership = useMembership();
  const qc = useQueryClient();
  const [params, setParams] = useSearchParams();
  const status = (params.get('status') ?? '') as '' | PaymentStatus;
  const [page, setPage] = useState(0);
  const [acting, setActing] = useState<{ payment: Payment; action: 'reject' | 'reverse' } | null>(null);
  const [refunding, setRefunding] = useState<Payment | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const list = useQuery({
    queryKey: ['payments', apartmentId, status, page],
    queryFn: () => api<Page<Payment>>(`${base}/payments?page=${page}&size=25${status ? `&status=${status}` : ''}`),
  });
  const refresh = () => {
    for (const k of ['payments', 'dues', 'dashboard', 'invoices', 'accounts']) void qc.invalidateQueries({ queryKey: [k, apartmentId] });
  };
  const confirm = useMutation({
    mutationFn: (id: string) => api<Payment>(`${base}/payments/${id}/confirm`, { method: 'POST' }),
    onSuccess: refresh,
  });

  return (
    <section>
      <h1>{t('payments.title')}</h1>
      <form className="toolbar" onSubmit={(e) => e.preventDefault()}>
        <SelectField label={t('payments.status')} value={status}
                     onChange={(e) => { setParams(e.target.value ? { status: e.target.value } : {}); setPage(0); }}>
          <option value="">{t('app.all')}</option>
          {STATUSES.map((s) => <option key={s} value={s}>{t(`status.${s}`)}</option>)}
        </SelectField>
      </form>
      <ErrorMessage error={confirm.error} />
      {acting && <ReasonForm key={acting.payment.id + acting.action} {...acting} onDone={() => { setActing(null); refresh(); }}
                             onCancel={() => setActing(null)} />}
      {refunding && <RefundForm key={refunding.id} payment={refunding} onCancel={() => setRefunding(null)}
                                onDone={() => { setRefunding(null); setNotice(t('payments.refundRequested')); refresh(); }} />}
      {notice && <p className="alert alert-info" role="status">{notice}</p>}

      {list.isLoading && <Loading />}
      <ErrorMessage error={list.error} onRetry={() => list.refetch()} />
      {list.data && list.data.items.length === 0 && <Empty />}
      {list.data && list.data.items.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('payments.number')}</th>
                <th scope="col">{t('dues.flat')}</th>
                <th scope="col">{t('payments.paidOn')}</th>
                <th scope="col">{t('payments.method')}</th>
                <th scope="col">{t('payments.reference')}</th>
                <th scope="col" className="num">{t('payments.amount')}</th>
                <th scope="col">{t('payments.allocatedTo')}</th>
                <th scope="col">{t('payments.status')}</th>
                <th scope="col"><span className="sr-only">{t('app.actions')}</span></th>
              </tr>
            </thead>
            <tbody>
              {list.data.items.map((p) => (
                <tr key={p.id}>
                  <td>{p.number}</td>
                  <td>{p.flatLabel}</td>
                  <td>{formatDate(p.paidOn, i18n.language)}</td>
                  <td>{t(`payments.methods.${p.method}`)}</td>
                  <td>{p.reference ?? p.evidenceNote ?? '—'}</td>
                  <td className="num"><Money value={p.amount} /></td>
                  <td>
                    {p.allocations.map((a) => (
                      <span key={a.invoiceId} className="alloc">{a.invoiceNumber ?? '—'} <Money value={a.amount} /></span>
                    ))}
                    {!isZero(p.unallocatedAmount) && <span className="alloc">{t('payments.advance')} <Money value={p.unallocatedAmount} /></span>}
                  </td>
                  <td>
                    <StatusBadge status={p.status} />
                    {p.rejectionReason && <span className="hint"> {p.rejectionReason}</span>}
                    {!isZero(p.refundedAmount) && <span className="hint"> {t('payments.refunded')} <Money value={p.refundedAmount} /></span>}
                    {p.receipt && <span className="alloc"><ReceiptDownload receiptId={p.receipt.id} receiptNo={p.receipt.receiptNo} /></span>}
                  </td>
                  <td className="actions">
                    {p.status === 'PENDING_CONFIRMATION' && (
                      <>
                        <button type="button" className="btn btn-primary btn-small" disabled={confirm.isPending}
                                onClick={() => confirm.mutate(p.id)}>{t('payments.confirm')}</button>
                        <button type="button" className="btn btn-secondary btn-small"
                                onClick={() => setActing({ payment: p, action: 'reject' })}>{t('payments.reject')}</button>
                      </>
                    )}
                    {p.method === 'ONLINE' && (p.status === 'CONFIRMED' || p.status === 'PARTIALLY_REFUNDED') && isAdmin(membership) && (
                      <button type="button" className="btn btn-danger btn-small" onClick={() => setRefunding(p)}>{t('payments.refund')}</button>
                    )}
                    {p.status === 'CONFIRMED' && p.method !== 'ONLINE' && isAdmin(membership) && (
                      <button type="button" className="btn btn-danger btn-small"
                              onClick={() => setActing({ payment: p, action: 'reverse' })}>{t('payments.reverse')}</button>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <Pager page={list.data.page} totalPages={list.data.totalPages} onPage={setPage} />
        </div>
      )}
    </section>
  );
}

function ReasonForm({ payment, action, onDone, onCancel }: {
  payment: Payment;
  action: 'reject' | 'reverse';
  onDone: () => void;
  onCancel: () => void;
}) {
  const { t } = useTranslation();
  const base = useApiBase();
  const [reason, setReason] = useState('');
  const submit = useMutation({
    mutationFn: () =>
      api<Payment>(`${base}/payments/${payment.id}/${action === 'reject' ? 'reject' : 'reversals'}`, {
        method: 'POST',
        body: JSON.stringify({ reason: reason.trim() }),
      }),
    onSuccess: onDone,
  });
  return (
    <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); submit.mutate(); }}>
      <h2>{t(action === 'reject' ? 'payments.rejectTitle' : 'payments.reverseTitle', { number: payment.number })}</h2>
      {action === 'reverse' && <p className="hint">{t('payments.reverseHint')}</p>}
      <Field label={t('payments.reason')} value={reason} maxLength={500} required onChange={(e) => setReason(e.target.value)} />
      <ErrorMessage error={submit.error} />
      <div className="actions">
        <button className={`btn ${action === 'reverse' ? 'btn-danger' : 'btn-primary'}`} disabled={!reason.trim() || submit.isPending}>
          {t(action === 'reject' ? 'payments.reject' : 'payments.reverse')}
        </button>
        <button type="button" className="btn btn-secondary" onClick={onCancel}>{t('app.cancel')}</button>
      </div>
    </form>
  );
}

/** Administrator refund of an online payment through the provider (retry-safe via Idempotency-Key). */
function RefundForm({ payment, onDone, onCancel }: { payment: Payment; onDone: () => void; onCancel: () => void }) {
  const { t } = useTranslation();
  const base = useApiBase();
  const [amount, setAmount] = useState('');
  const [reason, setReason] = useState('');
  const [key, renewKey] = useIdempotencyKey();
  const valid = MONEY_PATTERN.test(amount);
  const submit = useMutation({
    mutationFn: () =>
      api(`${base}/payments/${payment.id}/refunds`, {
        method: 'POST',
        headers: { 'Idempotency-Key': key() },
        body: JSON.stringify({ amount, reason: reason.trim() }),
      }),
    onSuccess: () => {
      renewKey();
      onDone();
    },
  });
  return (
    <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); if (valid) submit.mutate(); }}>
      <h2>{t('payments.refundTitle', { number: payment.number })}</h2>
      <p className="hint">{t('payments.refundHint')}</p>
      <Field label={t('payments.refundAmount')} inputMode="decimal" value={amount} required
             error={amount && !valid ? t('payments.amountInvalid') : undefined} onChange={(e) => setAmount(e.target.value.trim())} />
      <Field label={t('payments.reason')} value={reason} maxLength={500} required onChange={(e) => setReason(e.target.value)} />
      <ErrorMessage error={submit.error} />
      <div className="actions">
        <button className="btn btn-danger" disabled={!valid || !reason.trim() || submit.isPending}>{t('payments.refund')}</button>
        <button type="button" className="btn btn-secondary" onClick={onCancel}>{t('app.cancel')}</button>
      </div>
    </form>
  );
}
