import { useState, type FormEvent } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api, download } from '../../api/client';
import type { Account, Expense, ExpenseCategory, ExpenseMethod, ExpenseStatus, Page, Vendor } from '../../api/types';
import { Empty, ErrorMessage, Field, Loading, Pager, SelectField } from '../../components/common';
import { isAdmin, useMembership } from '../../components/Layout';
import { formatDate } from '../../lib/format';
import { isZero, Money, MONEY_PATTERN, periodStart, StatusBadge, todayIst, useApiBase, useIdempotencyKey } from '../billing/shared';

const STATUSES: ExpenseStatus[] = ['DRAFT', 'SUBMITTED', 'APPROVED', 'PARTIALLY_PAID', 'PAID', 'REJECTED', 'VOIDED'];
const METHODS: ExpenseMethod[] = ['BANK_TRANSFER', 'UPI', 'CHEQUE', 'CASH'];

export function categoryLabel(c: { labelEn: string; labelTe: string } | undefined | null, lang: string): string {
  if (!c) return '—';
  return lang === 'te-IN' ? c.labelTe : c.labelEn;
}

/**
 * Screen 9 (/admin/expenses): register, drafts with vendor and tanker fields, evidence, and the
 * submit → approve/reject → pay workflow. Approval and payment are separate actions; the server
 * enforces maker-checker and roles, the UI only hides actions a role cannot take.
 */
export function ExpensesPage() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const [status, setStatus] = useState<'' | ExpenseStatus>('');
  const [page, setPage] = useState(0);
  const [creating, setCreating] = useState(false);
  const [selected, setSelected] = useState<string | null>(null);
  const [exportError, setExportError] = useState<unknown>(null);
  const from = periodStart(todayIst());
  const to = todayIst();

  const list = useQuery({
    queryKey: ['expenses', apartmentId, status, page],
    queryFn: () => api<Page<Expense>>(`${base}/expenses?page=${page}&size=25${status ? `&status=${status}` : ''}`),
  });
  const exportFile = async (format: 'csv' | 'pdf') => {
    setExportError(null);
    try {
      const lang = i18n.language === 'te-IN' ? 'te-IN' : 'en-IN';
      await download(`${base}/exports/expenses?from=${from}&to=${to}&format=${format}&locale=${lang}`, `expenses-${from}-to-${to}.${format}`);
    } catch (e) {
      setExportError(e);
    }
  };

  return (
    <section>
      <div className="page-head">
        <h1>{t('expenses.title')}</h1>
        <button type="button" className="btn btn-primary" onClick={() => { setCreating(true); setSelected(null); }}>{t('expenses.new')}</button>
      </div>
      <form className="toolbar" onSubmit={(e) => e.preventDefault()}>
        <SelectField label={t('expenses.status')} value={status} onChange={(e) => { setStatus(e.target.value as ExpenseStatus | ''); setPage(0); }}>
          <option value="">{t('app.all')}</option>
          {STATUSES.map((s) => <option key={s} value={s}>{t(`status.${s}`)}</option>)}
        </SelectField>
        <div className="actions">
          <button type="button" className="btn btn-secondary btn-small" onClick={() => void exportFile('csv')}>{t('expenses.exportCsv')}</button>
          <button type="button" className="btn btn-secondary btn-small" onClick={() => void exportFile('pdf')}>{t('expenses.exportPdf')}</button>
        </div>
      </form>
      <ErrorMessage error={exportError} />
      {creating && <ExpenseForm onDone={(id) => { setCreating(false); setSelected(id); }} onCancel={() => setCreating(false)} />}
      {selected && <ExpenseDetail key={selected} id={selected} onClose={() => setSelected(null)} />}

      {list.isLoading && <Loading />}
      <ErrorMessage error={list.error} onRetry={() => list.refetch()} />
      {list.data && list.data.items.length === 0 && <Empty />}
      {list.data && list.data.items.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('expenses.number')}</th>
                <th scope="col">{t('expenses.date')}</th>
                <th scope="col">{t('expenses.category')}</th>
                <th scope="col">{t('expenses.payee')}</th>
                <th scope="col">{t('expenses.description')}</th>
                <th scope="col" className="num">{t('expenses.amount')}</th>
                <th scope="col">{t('expenses.status')}</th>
              </tr>
            </thead>
            <tbody>
              {list.data.items.map((e) => (
                <tr key={e.id}>
                  <td><button type="button" className="link-button" onClick={() => { setSelected(e.id); setCreating(false); }}>{e.number}</button></td>
                  <td>{formatDate(e.incurredDate, i18n.language)}</td>
                  <td>{categoryLabel({ labelEn: e.categoryLabelEn, labelTe: e.categoryLabelTe }, i18n.language)}</td>
                  <td>{e.vendorName ?? e.payeeName}</td>
                  <td>{e.description}{e.tanker && <span className="hint"> · {e.tanker.litres.toLocaleString('en-IN')} L</span>}</td>
                  <td className="num"><Money value={e.amount} /></td>
                  <td><StatusBadge status={e.status} /></td>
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

function ExpenseForm({ existing, onDone, onCancel }: { existing?: Expense; onDone: (id: string) => void; onCancel: () => void }) {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const categories = useQuery({ queryKey: ['expense-categories', apartmentId], queryFn: () => api<ExpenseCategory[]>(`${base}/expense-categories`) });
  const vendors = useQuery({ queryKey: ['vendors', apartmentId], queryFn: () => api<Vendor[]>(`${base}/vendors`) });
  const [f, setF] = useState({
    categoryId: existing?.categoryId ?? '',
    vendorId: existing?.vendorId ?? '',
    payeeName: existing?.payeeName ?? '',
    incurredDate: existing?.incurredDate ?? todayIst(),
    amount: existing?.amount ?? '',
    description: existing?.description ?? '',
    notes: existing?.notes ?? '',
    litres: existing?.tanker ? String(existing.tanker.litres) : '',
    deliveryDate: existing?.tanker?.deliveryDate ?? '',
    vehicleRef: existing?.tanker?.vehicleRef ?? '',
  });
  const [newVendor, setNewVendor] = useState('');
  const category = (categories.data ?? []).find((c) => c.id === f.categoryId);
  const amountOk = MONEY_PATTERN.test(f.amount);
  const litresOk = !category?.water || /^[1-9]\d{0,5}$/.test(f.litres);

  const addVendor = useMutation({
    mutationFn: () => api<Vendor>(`${base}/vendors`, { method: 'POST', body: JSON.stringify({ name: newVendor.trim() }) }),
    onSuccess: (v) => {
      void qc.invalidateQueries({ queryKey: ['vendors', apartmentId] });
      setF((x) => ({ ...x, vendorId: v.id }));
      setNewVendor('');
    },
  });
  const save = useMutation({
    mutationFn: () => {
      const body = {
        categoryId: f.categoryId,
        vendorId: f.vendorId || null,
        payeeName: f.vendorId ? null : f.payeeName.trim() || null,
        incurredDate: f.incurredDate,
        amount: f.amount,
        description: f.description.trim(),
        notes: f.notes.trim() || null,
        tanker: category?.water ? { litres: Number(f.litres), deliveryDate: f.deliveryDate || null, vehicleRef: f.vehicleRef.trim() || null } : null,
        version: existing?.version ?? null,
      };
      return existing
        ? api<Expense>(`${base}/expenses/${existing.id}`, { method: 'PATCH', body: JSON.stringify(body) })
        : api<Expense>(`${base}/expenses`, { method: 'POST', body: JSON.stringify(body) });
    },
    onSuccess: (e) => {
      void qc.invalidateQueries({ queryKey: ['expenses', apartmentId] });
      onDone(e.id);
    },
  });

  return (
    <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); if (amountOk && litresOk) save.mutate(); }}>
      <h2>{existing ? t('expenses.editTitle', { number: existing.number }) : t('expenses.newTitle')}</h2>
      {(categories.isLoading || vendors.isLoading) && <Loading />}
      <div className="grid-2">
        <SelectField label={t('expenses.category')} value={f.categoryId} required onChange={(e) => setF({ ...f, categoryId: e.target.value })}>
          <option value="">—</option>
          {(categories.data ?? []).filter((c) => c.active).map((c) => <option key={c.id} value={c.id}>{categoryLabel(c, i18n.language)}</option>)}
        </SelectField>
        <SelectField label={category?.water ? t('expenses.supplier') : t('expenses.vendor')} value={f.vendorId}
                     onChange={(e) => setF({ ...f, vendorId: e.target.value })}>
          <option value="">{t('expenses.noVendor')}</option>
          {(vendors.data ?? []).filter((v) => v.active).map((v) => <option key={v.id} value={v.id}>{v.name}</option>)}
        </SelectField>
        {!f.vendorId && !category?.water && (
          <Field label={t('expenses.payee')} value={f.payeeName} maxLength={150} onChange={(e) => setF({ ...f, payeeName: e.target.value })} />
        )}
        <div className="field">
          <Field label={t('expenses.newVendor')} value={newVendor} maxLength={150} onChange={(e) => setNewVendor(e.target.value)} />
          <button type="button" className="btn btn-secondary btn-small" disabled={!newVendor.trim() || addVendor.isPending}
                  onClick={() => addVendor.mutate()}>{t('expenses.addVendor')}</button>
        </div>
        <Field label={t('expenses.date')} type="date" value={f.incurredDate} max={todayIst()} required
               onChange={(e) => setF({ ...f, incurredDate: e.target.value })} />
        <Field label={t('expenses.amountInr')} inputMode="decimal" value={f.amount} required
               error={f.amount && !amountOk ? t('payments.amountInvalid') : undefined} onChange={(e) => setF({ ...f, amount: e.target.value.trim() })} />
        <Field label={t('expenses.description')} value={f.description} maxLength={300} required
               onChange={(e) => setF({ ...f, description: e.target.value })} />
        <Field label={t('expenses.notes')} value={f.notes} maxLength={1000} onChange={(e) => setF({ ...f, notes: e.target.value })} />
      </div>
      {category?.water && (
        <fieldset className="grid-2">
          <legend>{t('expenses.tankerTitle')}</legend>
          <Field label={t('expenses.litres')} inputMode="numeric" value={f.litres} required hint={t('expenses.unitPriceHint')}
                 error={f.litres && !litresOk ? t('expenses.litresInvalid') : undefined} onChange={(e) => setF({ ...f, litres: e.target.value.trim() })} />
          <Field label={t('expenses.deliveryDate')} type="date" value={f.deliveryDate} max={todayIst()}
                 onChange={(e) => setF({ ...f, deliveryDate: e.target.value })} />
          <Field label={t('expenses.vehicleRef')} value={f.vehicleRef} maxLength={30} onChange={(e) => setF({ ...f, vehicleRef: e.target.value })} />
        </fieldset>
      )}
      <ErrorMessage error={addVendor.error ?? save.error} />
      <div className="actions">
        <button className="btn btn-primary" disabled={!f.categoryId || !amountOk || !litresOk || !f.description.trim() || save.isPending}>
          {t('expenses.saveDraft')}
        </button>
        <button type="button" className="btn btn-secondary" onClick={onCancel}>{t('app.cancel')}</button>
      </div>
    </form>
  );
}

function ExpenseDetail({ id, onClose }: { id: string; onClose: () => void }) {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const membership = useMembership();
  const admin = isAdmin(membership);
  const [editing, setEditing] = useState(false);
  const [reasonFor, setReasonFor] = useState<null | { kind: 'reject' | 'void' | 'reverse'; paymentId?: string }>(null);
  const [reason, setReason] = useState('');
  const q = useQuery({ queryKey: ['expense', apartmentId, id], queryFn: () => api<Expense>(`${base}/expenses/${id}`) });
  const refresh = () => {
    for (const k of ['expense', 'expenses', 'accounts', 'dashboard', 'water']) void qc.invalidateQueries({ queryKey: [k, apartmentId] });
  };
  const act = useMutation({
    mutationFn: (path: string) => api<Expense>(`${base}/expenses/${id}/${path}`, { method: 'POST' }),
    onSuccess: refresh,
  });
  const withReason = useMutation({
    mutationFn: () => {
      const path = reasonFor!.kind === 'reverse' ? `payments/${reasonFor!.paymentId}/reverse` : reasonFor!.kind;
      return api<Expense>(`${base}/expenses/${id}/${path}`, { method: 'POST', body: JSON.stringify({ reason: reason.trim() }) });
    },
    onSuccess: () => { setReasonFor(null); setReason(''); refresh(); },
  });
  const e = q.data;
  if (q.isLoading) return <Loading />;
  if (!e) return <ErrorMessage error={q.error} />;
  if (editing) return <ExpenseForm existing={e} onDone={() => { setEditing(false); refresh(); }} onCancel={() => setEditing(false)} />;

  return (
    <div className="panel">
      <div className="page-head">
        <h2>{e.number} · <Money value={e.amount} strong /></h2>
        <StatusBadge status={e.status} />
      </div>
      <dl className="kv">
        <dt>{t('expenses.category')}</dt><dd>{categoryLabel({ labelEn: e.categoryLabelEn, labelTe: e.categoryLabelTe }, i18n.language)}</dd>
        <dt>{t('expenses.payee')}</dt><dd>{e.vendorName ?? e.payeeName}</dd>
        <dt>{t('expenses.date')}</dt><dd>{formatDate(e.incurredDate, i18n.language)}</dd>
        <dt>{t('expenses.description')}</dt><dd>{e.description}</dd>
        {e.notes && (<><dt>{t('expenses.notes')}</dt><dd>{e.notes}</dd></>)}
        {e.tanker && (
          <>
            <dt>{t('expenses.litres')}</dt><dd>{e.tanker.litres.toLocaleString('en-IN')}</dd>
            <dt>{t('expenses.deliveryDate')}</dt><dd>{formatDate(e.tanker.deliveryDate, i18n.language)}</dd>
            <dt>{t('expenses.pricePerLitre')}</dt><dd>₹{e.tanker.pricePerLitre}</dd>
          </>
        )}
        <dt>{t('expenses.paid')}</dt><dd><Money value={e.paidTotal} /></dd>
        {!isZero(e.outstanding) && e.status !== 'DRAFT' && (<><dt>{t('expenses.outstanding')}</dt><dd><Money value={e.outstanding} /></dd></>)}
        {e.decisionReason && (<><dt>{t('expenses.reason')}</dt><dd>{e.decisionReason}</dd></>)}
      </dl>

      <ErrorMessage error={act.error} />
      <div className="actions">
        {e.status === 'DRAFT' && (
          <>
            <button type="button" className="btn btn-secondary" onClick={() => setEditing(true)}>{t('expenses.edit')}</button>
            <button type="button" className="btn btn-primary" disabled={act.isPending} onClick={() => act.mutate('submit')}>{t('expenses.submit')}</button>
          </>
        )}
        {e.status === 'SUBMITTED' && admin && (
          <>
            <button type="button" className="btn btn-primary" disabled={act.isPending} onClick={() => act.mutate('approve')}>{t('expenses.approve')}</button>
            <button type="button" className="btn btn-secondary" onClick={() => setReasonFor({ kind: 'reject' })}>{t('expenses.reject')}</button>
          </>
        )}
        {admin && (e.status === 'DRAFT' || e.status === 'SUBMITTED' || (e.status === 'APPROVED' && isZero(e.paidTotal))) && (
          <button type="button" className="btn btn-danger" onClick={() => setReasonFor({ kind: 'void' })}>{t('expenses.void')}</button>
        )}
        <button type="button" className="btn btn-secondary" onClick={onClose}>{t('app.close')}</button>
      </div>
      {reasonFor && (
        <form onSubmit={(ev) => { ev.preventDefault(); withReason.mutate(); }}>
          <Field label={t('expenses.reason')} value={reason} maxLength={500} required onChange={(ev) => setReason(ev.target.value)} />
          <ErrorMessage error={withReason.error} />
          <button className="btn btn-danger btn-small" disabled={!reason.trim() || withReason.isPending}>{t(`expenses.${reasonFor.kind}`)}</button>
          <button type="button" className="btn btn-secondary btn-small" onClick={() => setReasonFor(null)}>{t('app.cancel')}</button>
        </form>
      )}

      {(e.status === 'APPROVED' || e.status === 'PARTIALLY_PAID') && <PayForm expense={e} onPaid={refresh} />}

      {e.payments.length > 0 && (
        <>
          <h3>{t('expenses.payments')}</h3>
          <ul className="card-list">
            {e.payments.map((p) => (
              <li key={p.id} className="card">
                <div className="card-head">
                  <span>{formatDate(p.paidOn, i18n.language)} · {t(`payments.methods.${p.method}`)} · {p.reference ?? '—'}</span>
                  <Money value={p.amount} />
                </div>
                {p.status === 'REVERSED' ? <p className="hint"><StatusBadge status="REVERSED" /> {p.reversalReason}</p>
                  : admin && <button type="button" className="btn btn-danger btn-small"
                                     onClick={() => setReasonFor({ kind: 'reverse', paymentId: p.id })}>{t('expenses.reverse')}</button>}
              </li>
            ))}
          </ul>
        </>
      )}
      <Attachments expense={e} onChange={refresh} />
    </div>
  );
}

function PayForm({ expense, onPaid }: { expense: Expense; onPaid: () => void }) {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const accounts = useQuery({ queryKey: ['accounts', apartmentId], queryFn: () => api<Account[]>(`${base}/accounts`) });
  const [method, setMethod] = useState<ExpenseMethod>('BANK_TRANSFER');
  const [accountId, setAccountId] = useState('');
  const [amount, setAmount] = useState('');
  const [paidOn, setPaidOn] = useState(todayIst());
  const [reference, setReference] = useState('');
  const [key, renewKey] = useIdempotencyKey();
  const usable = (accounts.data ?? []).filter((a) => (method === 'CASH' ? a.type === 'CASH' : a.type === 'BANK'));
  const account = accountId && usable.some((a) => a.id === accountId) ? accountId : usable[0]?.id ?? '';
  const amountOk = amount === '' || MONEY_PATTERN.test(amount);
  const pay = useMutation({
    mutationFn: () => api<Expense>(`${base}/expenses/${expense.id}/pay`, {
      method: 'POST',
      headers: { 'Idempotency-Key': key() },
      body: JSON.stringify({ accountId: account, amount: amount || null, paidOn, method, reference: reference.trim() || null }),
    }),
    onSuccess: () => { renewKey(); setAmount(''); setReference(''); onPaid(); },
  });
  return (
    <form className="panel" onSubmit={(e) => { e.preventDefault(); if (amountOk && account) pay.mutate(); }}>
      <h3>{t('expenses.payTitle')}</h3>
      <div className="grid-2">
        <SelectField label={t('payments.method')} value={method} onChange={(e) => setMethod(e.target.value as ExpenseMethod)}>
          {METHODS.map((m) => <option key={m} value={m}>{t(`payments.methods.${m}`)}</option>)}
        </SelectField>
        <SelectField label={t('payments.account')} value={account} onChange={(e) => setAccountId(e.target.value)}>
          {usable.map((a) => <option key={a.id} value={a.id}>{a.name}</option>)}
        </SelectField>
        <Field label={t('expenses.payAmount')} inputMode="decimal" value={amount} placeholder={expense.outstanding}
               error={amountOk ? undefined : t('payments.amountInvalid')} onChange={(e) => setAmount(e.target.value.trim())} />
        <Field label={t('payments.paidOn')} type="date" value={paidOn} max={todayIst()} onChange={(e) => setPaidOn(e.target.value)} />
        {method !== 'CASH' && <Field label={t('payments.reference')} value={reference} maxLength={100} required
                                     onChange={(e) => setReference(e.target.value)} />}
      </div>
      <ErrorMessage error={pay.error} />
      <button className="btn btn-primary" disabled={!account || !amountOk || (method !== 'CASH' && !reference.trim()) || pay.isPending}>
        {t('expenses.pay')}
      </button>
    </form>
  );
}

function Attachments({ expense, onChange }: { expense: Expense; onChange: () => void }) {
  const { t } = useTranslation();
  const base = useApiBase();
  const membership = useMembership();
  const [error, setError] = useState<unknown>(null);
  const upload = useMutation({
    mutationFn: (file: File) => {
      const form = new FormData();
      form.append('file', file);
      return api(`${base}/expenses/${expense.id}/attachments`, { method: 'POST', body: form });
    },
    onSuccess: onChange,
  });
  const rescan = useMutation({
    mutationFn: (id: string) => api(`${base}/attachments/${id}/rescan`, { method: 'POST' }),
    onSuccess: onChange,
  });
  const visibility = useMutation({
    mutationFn: ({ id, v }: { id: string; v: 'PRIVATE' | 'RESIDENTS' }) =>
      api(`${base}/attachments/${id}`, { method: 'PATCH', body: JSON.stringify({ visibility: v }) }),
    onSuccess: onChange,
  });
  return (
    <div>
      <h3>{t('expenses.attachments')}</h3>
      <p className="hint">{t('expenses.attachmentHint')}</p>
      {expense.attachments.length === 0 && <p className="state">{t('expenses.noAttachments')}</p>}
      <ul className="card-list">
        {expense.attachments.map((a) => (
          <li key={a.id} className="card">
            <div className="card-head">
              {a.downloadable ? (
                <button type="button" className="link-button" onClick={async () => {
                  setError(null);
                  try { await download(`${base}/attachments/${a.id}`, a.fileName); } catch (err) { setError(err); }
                }}>{a.fileName}</button>
              ) : (
                <span>{a.fileName}</span>
              )}
              <span className="badge badge-muted">{t(`expenses.visibility.${a.visibility}`)}</span>
            </div>
            {!a.downloadable && (
              <p className={a.scanStatus === 'INFECTED' ? 'alert alert-error' : 'hint'} role="status">
                {t(`expenses.scan.${a.scanStatus}`)}
              </p>
            )}
            {a.scanStatus === 'SCAN_FAILED' && (
              <button type="button" className="btn btn-secondary btn-small" disabled={rescan.isPending}
                      onClick={() => rescan.mutate(a.id)}>
                {t('expenses.scan.retry')}
              </button>
            )}
            {isAdmin(membership) && a.scanStatus !== 'INFECTED' && (
              <button type="button" className="btn btn-secondary btn-small" disabled={visibility.isPending}
                      onClick={() => visibility.mutate({ id: a.id, v: a.visibility === 'PRIVATE' ? 'RESIDENTS' : 'PRIVATE' })}>
                {a.visibility === 'PRIVATE' ? t('expenses.shareWithResidents') : t('expenses.makePrivate')}
              </button>
            )}
          </li>
        ))}
      </ul>
      {expense.status !== 'VOIDED' && expense.status !== 'REJECTED' && (
        <div className="field">
          <label htmlFor={`att-${expense.id}`}>{t('expenses.addAttachment')}</label>
          <input id={`att-${expense.id}`} type="file" accept="application/pdf,image/jpeg,image/png"
                 onChange={(ev) => { const f = ev.target.files?.[0]; if (f) upload.mutate(f); ev.target.value = ''; }} />
        </div>
      )}
      <ErrorMessage error={upload.error ?? visibility.error ?? rescan.error ?? error} />
    </div>
  );
}
