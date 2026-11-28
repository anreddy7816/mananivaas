import { useState, type FormEvent } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { ArrearsResult, BillingRule } from '../../api/types';
import { Empty, ErrorMessage, Field, Loading, SelectField } from '../../components/common';
import { isAdmin, useMembership } from '../../components/Layout';
import { formatPeriod, Money, MONEY_PATTERN, periodStart, todayIst, useApiBase } from './shared';
import { GatewaySetup } from '../payments/GatewaySetup';

/**
 * Billing settings. Rules are never edited: a new rule starts on the 1st of a month and closes the previous
 * one; issued invoices keep a snapshot of the rule they used. Late fees stay off until the owner approves them.
 */
export function BillingSettingsPage() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const membership = useMembership();
  const qc = useQueryClient();
  const rules = useQuery({ queryKey: ['billing-rules', apartmentId], queryFn: () => api<BillingRule[]>(`${base}/billing-rules`) });

  const arrears = useMutation({
    mutationFn: () => api<ArrearsResult>(`${base}/invoices/arrears`, { method: 'POST' }),
    onSuccess: () => {
      for (const k of ['invoices', 'dues', 'dashboard']) void qc.invalidateQueries({ queryKey: [k, apartmentId] });
    },
  });

  return (
    <section>
      <h1>{t('billing.title')}</h1>
      <h2>{t('billing.rules')}</h2>
      {rules.isLoading && <Loading />}
      <ErrorMessage error={rules.error} onRetry={() => rules.refetch()} />
      {rules.data && rules.data.length === 0 && <Empty>{t('billing.noRules')}</Empty>}
      {rules.data && rules.data.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('billing.version')}</th>
                <th scope="col">{t('billing.calculation')}</th>
                <th scope="col" className="num">{t('billing.charge')}</th>
                <th scope="col">{t('billing.dueDay')}</th>
                <th scope="col">{t('billing.from')}</th>
                <th scope="col">{t('billing.to')}</th>
              </tr>
            </thead>
            <tbody>
              {rules.data.map((r) => (
                <tr key={r.id}>
                  <td>v{r.ruleVersion}</td>
                  <td>{t(`billing.calc.${r.calculation}`)}</td>
                  <td className="num">
                    {r.calculation === 'FIXED' ? <Money value={r.amount} /> : t('billing.perSqft', { rate: r.ratePerSqft })}
                  </td>
                  <td>{r.dueDay}</td>
                  <td>{formatPeriod(r.effectiveFrom, i18n.language)}</td>
                  <td>{r.effectiveTo ? formatPeriod(periodStart(r.effectiveTo), i18n.language) : t('billing.current')}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <p className="hint">{t('billing.lateFeesOff')}</p>
      {isAdmin(membership) && <GatewaySetup />}

      <div className="grid-2">
        {isAdmin(membership) && <RuleForm />}
        <div className="panel">
          <h2>{t('billing.arrearsTitle')}</h2>
          <p className="hint">{t('billing.arrearsHint')}</p>
          <ErrorMessage error={arrears.error} />
          {arrears.data && (
            <p className="alert alert-success" role="status">
              {t('billing.arrearsDone', { count: arrears.data.invoicesCreated })} <Money value={arrears.data.totalAmount} />
            </p>
          )}
          <button type="button" className="btn btn-secondary" disabled={arrears.isPending} onClick={() => arrears.mutate()}>
            {t('billing.arrearsButton')}
          </button>
        </div>
      </div>
    </section>
  );
}

function RuleForm() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const current = periodStart(todayIst());
  const [form, setForm] = useState({ calculation: 'FIXED' as 'FIXED' | 'AREA', amount: '', ratePerSqft: '', dueDay: '10', effectiveFrom: current });
  const fixed = form.calculation === 'FIXED';
  const chargeValid = fixed ? MONEY_PATTERN.test(form.amount) : /^(?!0+(\.0+)?$)\d{1,8}(\.\d{1,4})?$/.test(form.ratePerSqft);
  const dueDayValid = /^([1-9]|[12]\d|3[01])$/.test(form.dueDay);
  const save = useMutation({
    mutationFn: () => api<BillingRule>(`${base}/billing-rules`, {
      method: 'POST',
      body: JSON.stringify({
        calculation: form.calculation,
        amount: fixed ? form.amount : null,
        ratePerSqft: fixed ? null : form.ratePerSqft,
        dueDay: Number(form.dueDay),
        effectiveFrom: form.effectiveFrom,
      }),
    }),
    onSuccess: () => void qc.invalidateQueries({ queryKey: ['billing-rules', apartmentId] }),
  });
  const starts = [-1, 0, 1, 2, 3].map((o) => periodStart(current, o));
  return (
    <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); if (chargeValid && dueDayValid) save.mutate(); }}>
      <h2>{t('billing.newRule')}</h2>
      <p className="hint">{t('billing.newRuleHint')}</p>
      <SelectField label={t('billing.calculation')} value={form.calculation}
                   onChange={(e) => setForm({ ...form, calculation: e.target.value as 'FIXED' | 'AREA' })}>
        <option value="FIXED">{t('billing.calc.FIXED')}</option>
        <option value="AREA">{t('billing.calc.AREA')}</option>
      </SelectField>
      {fixed ? (
        <Field label={t('billing.monthlyAmount')} inputMode="decimal" value={form.amount}
               error={form.amount && !chargeValid ? t('payments.amountInvalid') : undefined}
               onChange={(e) => setForm({ ...form, amount: e.target.value.trim() })} />
      ) : (
        <Field label={t('billing.rate')} inputMode="decimal" value={form.ratePerSqft}
               error={form.ratePerSqft && !chargeValid ? t('payments.amountInvalid') : undefined}
               onChange={(e) => setForm({ ...form, ratePerSqft: e.target.value.trim() })} />
      )}
      <Field label={t('billing.dueDay')} inputMode="numeric" value={form.dueDay}
             error={!dueDayValid ? t('billing.dueDayInvalid') : undefined}
             onChange={(e) => setForm({ ...form, dueDay: e.target.value.trim() })} />
      <SelectField label={t('billing.from')} value={form.effectiveFrom} onChange={(e) => setForm({ ...form, effectiveFrom: e.target.value })}>
        {starts.map((s) => <option key={s} value={s}>{formatPeriod(s, i18n.language)}</option>)}
      </SelectField>
      <ErrorMessage error={save.error} />
      {save.isSuccess && <p className="alert alert-success" role="status">{t('app.saved')}</p>}
      <button className="btn btn-primary" disabled={!chargeValid || !dueDayValid || save.isPending}>{t('app.save')}</button>
    </form>
  );
}
