import { useState, type FormEvent } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { InvoiceDetail, InvoiceStatus, InvoiceSummary, InvoiceType, Page } from '../../api/types';
import { Empty, ErrorMessage, Field, Loading, Pager, SelectField } from '../../components/common';
import { isAdmin, useMembership } from '../../components/Layout';
import { formatDate } from '../../lib/format';
import { formatPeriod, isZero, Money, SIGNED_MONEY_PATTERN, StatusBadge, useApiBase, useIdempotencyKey } from './shared';

const STATUSES: InvoiceStatus[] = ['ISSUED', 'PARTIALLY_PAID', 'PAID'];
const TYPES: InvoiceType[] = ['MAINTENANCE', 'ARREARS'];

/** Invoice table used by staff (all flats) and residents (own flats: the server filters). */
export function InvoiceTable({ items, detailBase }: { items: InvoiceSummary[]; detailBase: string }) {
  const { t, i18n } = useTranslation();
  return (
    <div className="table-wrap" tabIndex={0}>
      <table>
        <thead>
          <tr>
            <th scope="col">{t('invoices.number')}</th>
            <th scope="col">{t('dues.flat')}</th>
            <th scope="col">{t('invoices.period')}</th>
            <th scope="col">{t('invoices.type')}</th>
            <th scope="col">{t('invoices.dueDate')}</th>
            <th scope="col" className="num">{t('invoices.amountDue')}</th>
            <th scope="col" className="num">{t('invoices.paid')}</th>
            <th scope="col" className="num">{t('invoices.outstanding')}</th>
            <th scope="col">{t('invoices.status')}</th>
          </tr>
        </thead>
        <tbody>
          {items.map((i) => (
            <tr key={i.id}>
              <td><Link to={`${detailBase}/${i.id}`}>{i.number}</Link></td>
              <td>{i.flatLabel}</td>
              <td>{formatPeriod(i.period, i18n.language)}</td>
              <td>{t(`invoices.types.${i.type}`)}</td>
              <td>{formatDate(i.dueDate, i18n.language)}</td>
              <td className="num"><Money value={i.total} />{!isZero(i.adjustmentsTotal) && <span className="hint"> (<Money value={i.adjustmentsTotal} />)</span>}</td>
              <td className="num"><Money value={i.paidTotal} /></td>
              <td className="num"><Money value={i.outstanding} strong /></td>
              <td><StatusBadge status={i.status} /></td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function InvoicesPage() {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const [params, setParams] = useSearchParams();
  const flatId = params.get('flatId') ?? '';
  const status = params.get('status') ?? '';
  const type = params.get('type') ?? '';
  const [page, setPage] = useState(0);

  const setFilter = (name: string, value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(name, value);
    else next.delete(name);
    setParams(next);
    setPage(0);
  };
  const qs = new URLSearchParams({ page: String(page), size: '25' });
  if (flatId) qs.set('flatId', flatId);
  if (status) qs.set('status', status);
  if (type) qs.set('type', type);

  const list = useQuery({
    queryKey: ['invoices', apartmentId, flatId, status, type, page],
    queryFn: () => api<Page<InvoiceSummary>>(`${base}/invoices?${qs.toString()}`),
  });

  return (
    <section>
      <h1>{t('invoices.title')}</h1>
      <form className="toolbar" onSubmit={(e) => e.preventDefault()}>
        <SelectField label={t('invoices.status')} value={status} onChange={(e) => setFilter('status', e.target.value)}>
          <option value="">{t('app.all')}</option>
          {STATUSES.map((s) => <option key={s} value={s}>{t(`status.${s}`)}</option>)}
        </SelectField>
        <SelectField label={t('invoices.type')} value={type} onChange={(e) => setFilter('type', e.target.value)}>
          <option value="">{t('app.all')}</option>
          {TYPES.map((s) => <option key={s} value={s}>{t(`invoices.types.${s}`)}</option>)}
        </SelectField>
        {flatId && (
          <button type="button" className="btn btn-secondary" onClick={() => setFilter('flatId', '')}>{t('invoices.allFlats')}</button>
        )}
      </form>
      {list.isLoading && <Loading />}
      <ErrorMessage error={list.error} onRetry={() => list.refetch()} />
      {list.data && list.data.items.length === 0 && <Empty />}
      {list.data && list.data.items.length > 0 && (
        <>
          <InvoiceTable items={list.data.items} detailBase={`/s/${apartmentId}/admin/invoices`} />
          <Pager page={list.data.page} totalPages={list.data.totalPages} onPage={setPage} />
        </>
      )}
    </section>
  );
}

/** Breakdown, payments applied and corrections. The original total never changes; corrections are adjustments. */
export function InvoiceDetailPage() {
  const { t, i18n } = useTranslation();
  const { apartmentId, invoiceId } = useParams();
  const base = useApiBase();
  const membership = useMembership();
  const q = useQuery({
    queryKey: ['invoices', apartmentId, 'detail', invoiceId],
    queryFn: () => api<InvoiceDetail>(`${base}/invoices/${invoiceId}`),
  });
  if (q.isLoading) return <Loading />;
  if (q.error) return <ErrorMessage error={q.error} onRetry={() => q.refetch()} />;
  if (!q.data) return null;
  const { invoice: inv, items, adjustments, allocations } = q.data;

  return (
    <section>
      <h1>{t('invoices.detailTitle', { number: inv.number })}</h1>
      <p>
        {inv.flatLabel} · {t(`invoices.types.${inv.type}`)} · {formatPeriod(inv.period, i18n.language)} · <StatusBadge status={inv.status} />
      </p>
      <dl className="kpis kpis-compact">
        <div className="kpi"><dt>{t('invoices.issueDate')}</dt><dd>{formatDate(inv.issueDate, i18n.language)}</dd></div>
        <div className="kpi"><dt>{t('invoices.dueDate')}</dt><dd>{formatDate(inv.dueDate, i18n.language)}</dd></div>
        <div className="kpi"><dt>{t('invoices.outstanding')}</dt><dd><Money value={inv.outstanding} strong /></dd></div>
      </dl>

      <h2>{t('invoices.breakdown')}</h2>
      <table className="compact">
        <tbody>
          {items.map((it, idx) => (
            <tr key={idx}><th scope="row">{t(it.descriptionKey, { defaultValue: it.descriptionKey })}</th><td className="num"><Money value={it.amount} /></td></tr>
          ))}
          {adjustments.map((a) => (
            <tr key={a.id}>
              <th scope="row">{t('invoices.adjustment')}: {a.reason}<span className="hint"> · {a.approvedByName ?? '—'} · {formatDate(a.createdAt, i18n.language)}</span></th>
              <td className="num"><Money value={a.amount} /></td>
            </tr>
          ))}
          <tr><th scope="row">{t('invoices.paid')}</th><td className="num"><Money value={inv.paidTotal} /></td></tr>
          <tr><th scope="row">{t('invoices.outstanding')}</th><td className="num"><Money value={inv.outstanding} strong /></td></tr>
        </tbody>
      </table>

      <h2>{t('invoices.payments')}</h2>
      {allocations.length === 0 ? <Empty>{t('invoices.noPayments')}</Empty> : (
        <ul className="card-list">
          {allocations.map((a) => (
            <li key={a.paymentId + a.status} className="card">
              {a.paymentNumber} · {formatDate(a.paidOn, i18n.language)} · <Money value={a.amount} /> <StatusBadge status={a.status} />
            </li>
          ))}
        </ul>
      )}

      {isAdmin(membership) && <AdjustmentForm invoiceId={inv.id} />}
    </section>
  );
}

function AdjustmentForm({ invoiceId }: { invoiceId: string }) {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const [key, renewKey] = useIdempotencyKey();
  const [amount, setAmount] = useState('');
  const [reason, setReason] = useState('');
  const valid = SIGNED_MONEY_PATTERN.test(amount) && reason.trim().length > 0;
  const save = useMutation({
    mutationFn: () =>
      api<InvoiceDetail>(`${base}/invoices/${invoiceId}/adjustments`, {
        method: 'POST',
        headers: { 'Idempotency-Key': key() },
        body: JSON.stringify({ amount, reason: reason.trim() }),
      }),
    onSuccess: () => {
      renewKey();
      setAmount('');
      setReason('');
      for (const k of ['invoices', 'dues', 'dashboard']) void qc.invalidateQueries({ queryKey: [k, apartmentId] });
    },
  });
  return (
    <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); if (valid) save.mutate(); }}>
      <h2>{t('invoices.adjustTitle')}</h2>
      <p className="hint">{t('invoices.adjustHint')}</p>
      <Field label={t('invoices.adjustAmount')} inputMode="decimal" value={amount}
             error={amount && !SIGNED_MONEY_PATTERN.test(amount) ? t('payments.amountInvalid') : undefined}
             onChange={(e) => setAmount(e.target.value.trim())} />
      <Field label={t('payments.reason')} value={reason} maxLength={500} onChange={(e) => setReason(e.target.value)} />
      <ErrorMessage error={save.error} />
      {save.isSuccess && <p className="alert alert-success" role="status">{t('app.saved')}</p>}
      <button className="btn btn-primary" disabled={!valid || save.isPending}>{t('app.save')}</button>
    </form>
  );
}
