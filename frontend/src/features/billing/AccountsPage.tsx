import { useState, type FormEvent } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { Account, AccountType, CashbookEntry, Page } from '../../api/types';
import { Empty, ErrorMessage, Field, Loading, Pager, SelectField } from '../../components/common';
import { isAdmin, useMembership } from '../../components/Layout';
import { formatDate } from '../../lib/format';
import { Money, MONEY_PATTERN, todayIst, useApiBase } from './shared';

/** Society bank/cash accounts. Balances are the sum of the append-only cashbook; corrections are reversals. */
export function AccountsPage() {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const membership = useMembership();
  const [selected, setSelected] = useState<string | null>(null);
  const accounts = useQuery({ queryKey: ['accounts', apartmentId], queryFn: () => api<Account[]>(`${base}/accounts`) });
  const current = accounts.data?.find((a) => a.id === selected) ?? accounts.data?.[0];

  return (
    <section>
      <h1>{t('accounts.title')}</h1>
      {accounts.isLoading && <Loading />}
      <ErrorMessage error={accounts.error} onRetry={() => accounts.refetch()} />
      {accounts.data && accounts.data.length === 0 && <Empty>{t('accounts.none')}</Empty>}
      {accounts.data && accounts.data.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('accounts.name')}</th>
                <th scope="col">{t('accounts.type')}</th>
                <th scope="col">{t('accounts.opening')}</th>
                <th scope="col" className="num">{t('accounts.balance')}</th>
              </tr>
            </thead>
            <tbody>
              {accounts.data.map((a) => (
                <tr key={a.id} aria-selected={current?.id === a.id}>
                  <td>
                    <button type="button" className="link" onClick={() => setSelected(a.id)}>{a.name}</button>
                    {a.maskedDetails && <span className="hint"> {a.maskedDetails}</span>}
                  </td>
                  <td>{t(`accounts.types.${a.type}`)}</td>
                  <td><Money value={a.openingBalance} /></td>
                  <td className="num"><Money value={a.balance} strong /></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {current && <Entries account={current} />}
      <div className="grid-2">
        {accounts.data && accounts.data.length >= 2 && <TransferForm accounts={accounts.data} />}
        {isAdmin(membership) && <CreateAccountForm />}
      </div>
    </section>
  );
}

function Entries({ account }: { account: Account }) {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const [page, setPage] = useState(0);
  const q = useQuery({
    queryKey: ['accounts', apartmentId, 'entries', account.id, page],
    queryFn: () => api<Page<CashbookEntry>>(`${base}/accounts/${account.id}/entries?page=${page}&size=25`),
  });
  return (
    <>
      <h2>{t('accounts.entriesTitle', { name: account.name })}</h2>
      {q.isLoading && <Loading />}
      <ErrorMessage error={q.error} onRetry={() => q.refetch()} />
      {q.data && q.data.items.length === 0 && <Empty />}
      {q.data && q.data.items.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('accounts.date')}</th>
                <th scope="col">{t('accounts.kind')}</th>
                <th scope="col">{t('accounts.description')}</th>
                <th scope="col" className="num">{t('payments.amount')}</th>
              </tr>
            </thead>
            <tbody>
              {q.data.items.map((e) => (
                <tr key={e.id}>
                  <td>{formatDate(e.effectiveDate, i18n.language)}</td>
                  <td>{t(`accounts.kinds.${e.eventKind}`)}</td>
                  <td>{e.description ?? '—'}</td>
                  <td className="num"><Money value={e.amount} /></td>
                </tr>
              ))}
            </tbody>
          </table>
          <Pager page={q.data.page} totalPages={q.data.totalPages} onPage={setPage} />
        </div>
      )}
    </>
  );
}

function TransferForm({ accounts }: { accounts: Account[] }) {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const [form, setForm] = useState({ fromAccountId: accounts[0].id, toAccountId: accounts[1].id, amount: '', transferDate: todayIst(), reference: '' });
  const valid = MONEY_PATTERN.test(form.amount) && form.fromAccountId !== form.toAccountId;
  const save = useMutation({
    mutationFn: () => api(`${base}/accounts/transfers`, {
      method: 'POST',
      body: JSON.stringify({ ...form, reference: form.reference.trim() || null }),
    }),
    onSuccess: () => {
      setForm({ ...form, amount: '', reference: '' });
      void qc.invalidateQueries({ queryKey: ['accounts', apartmentId] });
      void qc.invalidateQueries({ queryKey: ['dashboard', apartmentId] });
    },
  });
  return (
    <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); if (valid) save.mutate(); }}>
      <h2>{t('accounts.transfer')}</h2>
      <p className="hint">{t('accounts.transferHint')}</p>
      <SelectField label={t('accounts.from')} value={form.fromAccountId} onChange={(e) => setForm({ ...form, fromAccountId: e.target.value })}>
        {accounts.map((a) => <option key={a.id} value={a.id}>{a.name}</option>)}
      </SelectField>
      <SelectField label={t('accounts.to')} value={form.toAccountId} onChange={(e) => setForm({ ...form, toAccountId: e.target.value })}>
        {accounts.map((a) => <option key={a.id} value={a.id}>{a.name}</option>)}
      </SelectField>
      <Field label={t('payments.amount')} inputMode="decimal" value={form.amount}
             error={form.amount && !MONEY_PATTERN.test(form.amount) ? t('payments.amountInvalid') : undefined}
             onChange={(e) => setForm({ ...form, amount: e.target.value.trim() })} />
      <Field label={t('accounts.date')} type="date" max={todayIst()} value={form.transferDate}
             onChange={(e) => setForm({ ...form, transferDate: e.target.value })} />
      <Field label={t('payments.reference')} value={form.reference} maxLength={100} onChange={(e) => setForm({ ...form, reference: e.target.value })} />
      <ErrorMessage error={save.error} />
      {save.isSuccess && <p className="alert alert-success" role="status">{t('app.saved')}</p>}
      <button className="btn btn-primary" disabled={!valid || save.isPending}>{t('accounts.transfer')}</button>
    </form>
  );
}

function CreateAccountForm() {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const empty = { name: '', type: 'BANK' as AccountType, accountLast4: '', openingDate: todayIst(), openingBalance: '0.00' };
  const [form, setForm] = useState(empty);
  const openingValid = /^\d{1,13}(\.\d{1,2})?$/.test(form.openingBalance);
  const last4Valid = !form.accountLast4 || /^\d{4}$/.test(form.accountLast4);
  const valid = form.name.trim() && openingValid && last4Valid;
  const save = useMutation({
    mutationFn: () => api(`${base}/accounts`, {
      method: 'POST',
      body: JSON.stringify({ ...form, name: form.name.trim(), accountLast4: form.accountLast4 || null }),
    }),
    onSuccess: () => {
      setForm(empty);
      void qc.invalidateQueries({ queryKey: ['accounts', apartmentId] });
      void qc.invalidateQueries({ queryKey: ['dashboard', apartmentId] });
    },
  });
  return (
    <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); if (valid) save.mutate(); }}>
      <h2>{t('accounts.add')}</h2>
      <Field label={t('accounts.name')} value={form.name} maxLength={100} onChange={(e) => setForm({ ...form, name: e.target.value })} />
      <SelectField label={t('accounts.type')} value={form.type} onChange={(e) => setForm({ ...form, type: e.target.value as AccountType })}>
        <option value="BANK">{t('accounts.types.BANK')}</option>
        <option value="CASH">{t('accounts.types.CASH')}</option>
      </SelectField>
      {form.type === 'BANK' && (
        <Field label={t('accounts.last4')} hint={t('accounts.last4Hint')} inputMode="numeric" maxLength={4} value={form.accountLast4}
               error={!last4Valid ? t('accounts.last4Invalid') : undefined}
               onChange={(e) => setForm({ ...form, accountLast4: e.target.value.trim() })} />
      )}
      <Field label={t('accounts.openingDate')} type="date" max={todayIst()} value={form.openingDate}
             onChange={(e) => setForm({ ...form, openingDate: e.target.value })} />
      <Field label={t('accounts.opening')} hint={t('accounts.openingHint')} inputMode="decimal" value={form.openingBalance}
             error={!openingValid ? t('payments.amountInvalid') : undefined}
             onChange={(e) => setForm({ ...form, openingBalance: e.target.value.trim() })} />
      <ErrorMessage error={save.error} />
      <button className="btn btn-primary" disabled={!valid || save.isPending}>{t('app.save')}</button>
    </form>
  );
}
