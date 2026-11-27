import { useState, type FormEvent } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { Account, AllocationPreview, Payment, PaymentMethod } from '../../api/types';
import { ErrorMessage, Field, SelectField } from '../../components/common';
import { useMembership } from '../../components/Layout';
import { isZero, Money, MONEY_PATTERN, StatusBadge, todayIst, useApiBase, useIdempotencyKey } from './shared';

const METHODS: PaymentMethod[] = ['UPI', 'BANK_TRANSFER', 'CHEQUE', 'CASH'];

/**
 * Manual (offline) payment entry. The allocation (oldest invoice first, rest as advance) is computed by the
 * server and shown before saving. A reference or evidence note is mandatory; a screenshot alone is not proof.
 */
export function ManualPaymentForm({ flatId, flatLabel, onClose }: { flatId: string; flatLabel: string; onClose: () => void }) {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const membership = useMembership();
  const [key, renewKey] = useIdempotencyKey();
  const [form, setForm] = useState({
    amount: '',
    method: 'UPI' as PaymentMethod,
    reference: '',
    paidOn: todayIst(),
    accountId: '',
    evidenceNote: '',
    confirmNow: false,
  });
  const cash = form.method === 'CASH';
  const amountValid = MONEY_PATTERN.test(form.amount);

  const accounts = useQuery({ queryKey: ['accounts', apartmentId], queryFn: () => api<Account[]>(`${base}/accounts`) });
  const eligible = (accounts.data ?? []).filter((a) => a.active && (cash ? a.type === 'CASH' : a.type === 'BANK'));
  const accountId = eligible.some((a) => a.id === form.accountId) ? form.accountId : (eligible[0]?.id ?? '');

  const preview = useQuery({
    queryKey: ['allocation-preview', apartmentId, flatId, form.amount],
    enabled: amountValid,
    queryFn: () =>
      api<AllocationPreview>(`${base}/payments/allocation-preview`, {
        method: 'POST',
        body: JSON.stringify({ flatId, amount: form.amount }),
      }),
  });

  const save = useMutation({
    mutationFn: () =>
      api<Payment>(`${base}/payments/manual`, {
        method: 'POST',
        headers: { 'Idempotency-Key': key() },
        body: JSON.stringify({
          flatId,
          amount: form.amount,
          method: form.method,
          reference: form.reference.trim() || null,
          paidOn: form.paidOn,
          accountId,
          evidenceNote: form.evidenceNote.trim() || null,
          confirmNow: form.confirmNow,
        }),
      }),
    onSuccess: () => {
      renewKey();
      for (const k of ['dues', 'dashboard', 'payments', 'invoices', 'accounts']) void qc.invalidateQueries({ queryKey: [k, apartmentId] });
    },
  });

  const referenceMissing = !cash && !form.reference.trim();
  const evidenceMissing = cash && !form.reference.trim() && !form.evidenceNote.trim();
  const canSubmit = amountValid && !!accountId && !referenceMissing && !evidenceMissing && !save.isPending;

  if (save.data) {
    return (
      <div className="panel" role="status" aria-live="polite">
        <h2>{t('payments.recordTitle', { flat: flatLabel })}</h2>
        <p>
          {t('payments.saved', { number: save.data.number })} <Money value={save.data.amount} /> <StatusBadge status={save.data.status} />
        </p>
        {save.data.status === 'PENDING_CONFIRMATION' && <p className="hint">{t('payments.pendingHint')}</p>}
        <button type="button" className="btn btn-secondary" onClick={onClose}>{t('app.close')}</button>
      </div>
    );
  }

  return (
    <form className="panel" aria-labelledby="pay-title" onSubmit={(e: FormEvent) => { e.preventDefault(); if (canSubmit) save.mutate(); }}>
      <h2 id="pay-title">{t('payments.recordTitle', { flat: flatLabel })}</h2>
      <div className="grid-2">
        <Field label={t('payments.amount')} inputMode="decimal" autoComplete="off" value={form.amount} required
               error={form.amount && !amountValid ? t('payments.amountInvalid') : undefined}
               onChange={(e) => setForm({ ...form, amount: e.target.value.trim() })} />
        <SelectField label={t('payments.method')} value={form.method}
                     onChange={(e) => setForm({ ...form, method: e.target.value as PaymentMethod })}>
          {METHODS.map((m) => <option key={m} value={m}>{t(`payments.methods.${m}`)}</option>)}
        </SelectField>
        <Field label={cash ? t('payments.receiptRef') : t('payments.reference')} value={form.reference} maxLength={100}
               hint={cash ? t('payments.receiptRefHint') : t('payments.referenceHint')}
               error={save.isError && referenceMissing ? t('payments.referenceRequired') : undefined}
               onChange={(e) => setForm({ ...form, reference: e.target.value })} />
        <Field label={t('payments.paidOn')} type="date" max={todayIst()} value={form.paidOn} required
               onChange={(e) => setForm({ ...form, paidOn: e.target.value })} />
        <SelectField label={t('payments.account')} value={accountId}
                     onChange={(e) => setForm({ ...form, accountId: e.target.value })}>
          {eligible.length === 0 && <option value="">{cash ? t('payments.noCashAccount') : t('payments.noBankAccount')}</option>}
          {eligible.map((a) => <option key={a.id} value={a.id}>{a.name}{a.maskedDetails ? ` (${a.maskedDetails})` : ''}</option>)}
        </SelectField>
        <Field label={t('payments.evidenceNote')} value={form.evidenceNote} maxLength={500}
               hint={t('payments.evidenceHint')}
               error={evidenceMissing && form.amount ? t('payments.evidenceRequired') : undefined}
               onChange={(e) => setForm({ ...form, evidenceNote: e.target.value })} />
      </div>

      {preview.data && (
        <div className="preview" aria-live="polite">
          <h3>{t('payments.allocationTitle')}</h3>
          {preview.data.allocations.length === 0 ? (
            <p className="hint">{t('payments.nothingDue')}</p>
          ) : (
            <ul>
              {preview.data.allocations.map((a) => (
                <li key={a.invoiceId}>{a.number}: <Money value={a.amount} /></li>
              ))}
            </ul>
          )}
          {!isZero(preview.data.advance) && <p>{t('payments.advance')} <Money value={preview.data.advance} /></p>}
        </div>
      )}
      <ErrorMessage error={preview.error} />

      {membership && (
        <label className="checkbox">
          <input type="checkbox" checked={form.confirmNow} onChange={(e) => setForm({ ...form, confirmNow: e.target.checked })} />
          {t('payments.confirmNow')}
        </label>
      )}
      <ErrorMessage error={save.error} />
      <div className="actions">
        <button className="btn btn-primary" disabled={!canSubmit}>{t('payments.save')}</button>
        <button type="button" className="btn btn-secondary" onClick={onClose}>{t('app.cancel')}</button>
      </div>
    </form>
  );
}
