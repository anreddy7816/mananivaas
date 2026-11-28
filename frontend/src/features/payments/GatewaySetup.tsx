import { useState, type FormEvent } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { Account, GatewayAccount } from '../../api/types';
import { ErrorMessage, Loading, SelectField } from '../../components/common';
import { StatusBadge, useApiBase } from '../billing/shared';

/** Admin: link the society to the (mock) payment gateway. Real providers stay unavailable until approved. */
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
  const active = (gateways.data ?? []).find((g) => g.status === 'ACTIVE');
  const refresh = () => {
    void qc.invalidateQueries({ queryKey: ['gateway-accounts', apartmentId] });
    void qc.invalidateQueries({ queryKey: ['online-availability', apartmentId] });
  };
  const link = useMutation({
    mutationFn: () => api<GatewayAccount>(`${base}/gateway-accounts`, {
      method: 'POST',
      body: JSON.stringify({ provider: 'MOCK', clearingAccountId: clearing || clearingAccounts[0]?.id, settlementAccountId: bank || bankAccounts[0]?.id }),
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
      ) : gateways.data && accounts.data && (
        clearingAccounts.length === 0 || bankAccounts.length === 0 ? <p className="state">{t('gateway.needClearing')}</p> : (
          <form onSubmit={(e: FormEvent) => { e.preventDefault(); link.mutate(); }}>
            <p>{t('gateway.none')}</p>
            <div className="grid-2">
              <SelectField label={t('gateway.clearingAccount')} value={clearing || clearingAccounts[0].id} onChange={(e) => setClearing(e.target.value)}>
                {clearingAccounts.map((a) => <option key={a.id} value={a.id}>{a.name}</option>)}
              </SelectField>
              <SelectField label={t('gateway.settlementAccount')} value={bank || bankAccounts[0].id} onChange={(e) => setBank(e.target.value)}>
                {bankAccounts.map((a) => <option key={a.id} value={a.id}>{a.name}</option>)}
              </SelectField>
            </div>
            <ErrorMessage error={link.error} />
            <button className="btn btn-primary" disabled={link.isPending}>{t('gateway.link')}</button>
          </form>
        )
      )}
    </div>
  );
}
