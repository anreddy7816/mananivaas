import { useState, type FormEvent } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { Account, GatewayAccount } from '../../api/types';
import { ErrorMessage, Field, Loading, SelectField } from '../../components/common';
import { StatusBadge, useApiBase } from '../billing/shared';

/**
 * Admin: link the society to a payment gateway. The mock is active at once (dev/test only). A Razorpay link
 * names the society's own Razorpay account id and waits until the platform verifies KYC and direct settlement.
 */
export function GatewaySetup() {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const gateways = useQuery({ queryKey: ['gateway-accounts', apartmentId], queryFn: () => api<GatewayAccount[]>(`${base}/gateway-accounts`) });
  const accounts = useQuery({ queryKey: ['accounts', apartmentId], queryFn: () => api<Account[]>(`${base}/accounts`) });
  const clearingAccounts = (accounts.data ?? []).filter((a) => a.type === 'CLEARING');
  const bankAccounts = (accounts.data ?? []).filter((a) => a.type === 'BANK');
  const [clearing, setClearing] = useState('');
  const [bank, setBank] = useState('');
  const [provider, setProvider] = useState<'MOCK' | 'RAZORPAY'>('MOCK');
  const [merchantRef, setMerchantRef] = useState('');
  const pending = (gateways.data ?? []).find((g) => g.status === 'PENDING_VERIFICATION');
  const active = (gateways.data ?? []).find((g) => g.status === 'ACTIVE');
  const refresh = () => {
    void qc.invalidateQueries({ queryKey: ['gateway-accounts', apartmentId] });
    void qc.invalidateQueries({ queryKey: ['online-availability', apartmentId] });
  };
  const link = useMutation({
    mutationFn: () => api<GatewayAccount>(`${base}/gateway-accounts`, {
      method: 'POST',
      body: JSON.stringify({ provider, clearingAccountId: clearing || clearingAccounts[0]?.id, settlementAccountId: bank || bankAccounts[0]?.id,
        merchantRef: provider === 'RAZORPAY' ? merchantRef.trim() : null }),
    }),
    onSuccess: refresh,
  });
  const suspend = useMutation({
    mutationFn: (id: string) => api<GatewayAccount>(`${base}/gateway-accounts/${id}/suspend`, { method: 'POST' }),
    onSuccess: refresh,
  });

  return (
    <div className="panel">
      <h2>{t('gateway.title')}</h2>
      <p className="hint">{t('gateway.help')}</p>
      {(gateways.isLoading || accounts.isLoading) && <Loading />}
      <ErrorMessage error={gateways.error ?? accounts.error} />
      {active ? (
        <>
          <dl className="kv">
            <dt>{t('gateway.provider')}</dt>
            <dd>{active.provider} <StatusBadge status={active.status} /></dd>
            <dt>{t('gateway.merchantRef')}</dt>
            <dd>{active.merchantRef}</dd>
          </dl>
          <ErrorMessage error={suspend.error} />
          <button type="button" className="btn btn-danger btn-small" disabled={suspend.isPending} onClick={() => suspend.mutate(active.id)}>
            {t('gateway.suspend')}
          </button>
        </>
      ) : pending ? (
        <div className="alert alert-info" role="status">
          <p>{t('gateway.pending', { provider: pending.provider, ref: pending.merchantRef })}</p>
        </div>
      ) : gateways.data && accounts.data && (
        clearingAccounts.length === 0 || bankAccounts.length === 0 ? <p className="state">{t('gateway.needClearing')}</p> : (
          <form onSubmit={(e: FormEvent) => { e.preventDefault(); link.mutate(); }}>
            <p>{t('gateway.none')}</p>
            <div className="grid-2">
              <SelectField label={t('gateway.provider')} value={provider} onChange={(e) => setProvider(e.target.value as 'MOCK' | 'RAZORPAY')}>
                <option value="MOCK">{t('gateway.providers.MOCK')}</option>
                <option value="RAZORPAY">{t('gateway.providers.RAZORPAY')}</option>
              </SelectField>
              {provider === 'RAZORPAY' && (
                <Field label={t('gateway.razorpayAccount')} value={merchantRef} maxLength={100} required hint={t('gateway.razorpayHint')}
                       onChange={(e) => setMerchantRef(e.target.value)} />
              )}
              <SelectField label={t('gateway.clearingAccount')} value={clearing || clearingAccounts[0].id} onChange={(e) => setClearing(e.target.value)}>
                {clearingAccounts.map((a) => <option key={a.id} value={a.id}>{a.name}</option>)}
              </SelectField>
              <SelectField label={t('gateway.settlementAccount')} value={bank || bankAccounts[0].id} onChange={(e) => setBank(e.target.value)}>
                {bankAccounts.map((a) => <option key={a.id} value={a.id}>{a.name}</option>)}
              </SelectField>
            </div>
            <ErrorMessage error={link.error} />
            <button className="btn btn-primary" disabled={link.isPending || (provider === 'RAZORPAY' && !merchantRef.trim())}>{t('gateway.link')}</button>
          </form>
        )
      )}
    </div>
  );
}
