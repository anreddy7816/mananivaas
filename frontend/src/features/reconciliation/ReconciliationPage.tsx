import { useState, type FormEvent } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type {
  Account, BankImportCommit, BankImportPreview, BankLine, BankMapping, GatewayAccount, Page, PaymentEvent, Settlement,
  UnmatchedResponse,
} from '../../api/types';
import { Empty, ErrorMessage, Field, Loading, SelectField } from '../../components/common';
import { formatDate } from '../../lib/format';
import { Money, StatusBadge, useApiBase } from '../billing/shared';

const DATE_FORMATS = ['dd/MM/yyyy', 'dd-MM-yyyy', 'yyyy-MM-dd', 'dd-MMM-yyyy', 'dd/MM/yy'];

/** Reads the header row of a CSV file (display only; the server parses the file). */
export function csvHeader(firstLine: string): string[] {
  const out: string[] = [];
  let cur = '';
  let quoted = false;
  for (let i = 0; i < firstLine.length; i++) {
    const c = firstLine[i];
    if (c === '"') {
      if (quoted && firstLine[i + 1] === '"') { cur += '"'; i++; } else { quoted = !quoted; }
    } else if (c === ',' && !quoted) {
      out.push(cur.trim());
      cur = '';
    } else {
      cur += c;
    }
  }
  out.push(cur.trim());
  return out.map((h) => h.replace(/^﻿/, '')).filter((h) => h.length > 0);
}

/**
 * Supporting screen: bank statement import with explicit column mapping, matching bank lines to
 * cashbook entries (confirmed by a person), provider settlements and provider events needing review.
 */
export function ReconciliationPage() {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const accounts = useQuery({ queryKey: ['accounts', apartmentId], queryFn: () => api<Account[]>(`${base}/accounts`) });
  const reconcilable = (accounts.data ?? []).filter((a) => a.type !== 'CASH');
  const [accountId, setAccountId] = useState('');
  const current = accountId || reconcilable[0]?.id || '';

  return (
    <section>
      <h1>{t('recon.title')}</h1>
      {accounts.isLoading && <Loading />}
      <ErrorMessage error={accounts.error} />
      {reconcilable.length > 0 && (
        <SelectField label={t('recon.account')} value={current} onChange={(e) => setAccountId(e.target.value)}>
          {reconcilable.map((a) => <option key={a.id} value={a.id}>{a.name} ({t(`accounts.types.${a.type}`)})</option>)}
        </SelectField>
      )}
      {current && <BankImport accountId={current} />}
      {current && <UnmatchedLines accountId={current} />}
      <Settlements />
      <ProviderEvents />
    </section>
  );
}

function BankImport({ accountId }: { accountId: string }) {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const [file, setFile] = useState<File | null>(null);
  const [header, setHeader] = useState<string[]>([]);
  const [split, setSplit] = useState(true);
  const [m, setM] = useState<BankMapping>({ dateColumn: '', dateFormat: 'dd/MM/yyyy' });
  const [preview, setPreview] = useState<BankImportPreview | null>(null);
  const [done, setDone] = useState<BankImportCommit | null>(null);

  const onFile = async (f: File | null) => {
    setFile(f);
    setPreview(null);
    setDone(null);
    if (!f) return setHeader([]);
    const first = (await f.slice(0, 8192).text()).split(/\r?\n/)[0] ?? '';
    setHeader(csvHeader(first));
  };
  const runPreview = useMutation({
    mutationFn: () => {
      const mapping: BankMapping = split
        ? { ...m, amountColumn: undefined }
        : { ...m, creditColumn: undefined, debitColumn: undefined };
      const form = new FormData();
      form.append('file', file!);
      form.append('accountId', accountId);
      form.append('mapping', JSON.stringify(mapping));
      return api<BankImportPreview>(`${base}/bank-imports/preview`, { method: 'POST', body: form });
    },
    onSuccess: (p) => { setPreview(p); setDone(null); },
  });
  const commit = useMutation({
    mutationFn: () => api<BankImportCommit>(`${base}/bank-imports/${preview!.importId}/commit`, { method: 'POST' }),
    onSuccess: (r) => {
      setDone(r);
      setPreview(null);
      void qc.invalidateQueries({ queryKey: ['unmatched', apartmentId] });
      void qc.invalidateQueries({ queryKey: ['dashboard', apartmentId] });
    },
  });
  const col = (label: string, field: keyof BankMapping, optional = false) => (
    <SelectField label={label} value={(m[field] as string) ?? ''} required={!optional}
                 onChange={(e) => setM({ ...m, [field]: e.target.value || undefined })}>
      <option value="">{t('recon.none')}</option>
      {header.map((h) => <option key={h} value={h}>{h}</option>)}
    </SelectField>
  );

  return (
    <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); if (file) runPreview.mutate(); }}>
      <h2>{t('recon.importTitle')}</h2>
      <p className="hint">{t('recon.importHelp')}</p>
      <div className="field">
        <label htmlFor="stmt-file">{t('recon.file')}</label>
        <input id="stmt-file" type="file" accept=".csv,text/csv" onChange={(e) => void onFile(e.target.files?.[0] ?? null)} />
      </div>
      {header.length > 0 && (
        <div className="grid-2">
          {col(t('recon.dateColumn'), 'dateColumn')}
          <SelectField label={t('recon.dateFormat')} value={m.dateFormat} onChange={(e) => setM({ ...m, dateFormat: e.target.value })}>
            {DATE_FORMATS.map((f) => <option key={f} value={f}>{f}</option>)}
          </SelectField>
          <SelectField label={t('recon.amountStyle')} value={split ? 'split' : 'signed'} onChange={(e) => setSplit(e.target.value === 'split')}>
            <option value="split">{t('recon.split')}</option>
            <option value="signed">{t('recon.signed')}</option>
          </SelectField>
          {split ? (
            <>
              {col(t('recon.creditColumn'), 'creditColumn')}
              {col(t('recon.debitColumn'), 'debitColumn')}
            </>
          ) : col(t('recon.amountColumn'), 'amountColumn')}
          {col(t('recon.referenceColumn'), 'referenceColumn', true)}
          {col(t('recon.descriptionColumn'), 'descriptionColumn', true)}
        </div>
      )}
      <ErrorMessage error={runPreview.error} />
      <div className="actions">
        <button className="btn btn-secondary" disabled={!file || !m.dateColumn || runPreview.isPending}>{t('recon.preview')}</button>
      </div>
      {preview && (
        <div className="preview">
          <p>{t('recon.previewSummary', { total: preview.totalRows, errors: preview.errorRows, duplicates: preview.duplicateRows })}</p>
          <div className="table-wrap" tabIndex={0}>
            <table>
              <thead>
                <tr>
                  <th scope="col">{t('recon.line')}</th>
                  <th scope="col">{t('recon.date')}</th>
                  <th scope="col" className="num">{t('recon.amount')}</th>
                  <th scope="col">{t('recon.reference')}</th>
                  <th scope="col">{t('recon.description')}</th>
                  <th scope="col">{t('payments.status')}</th>
                </tr>
              </thead>
              <tbody>
                {preview.lines.map((l) => (
                  <tr key={l.lineNo}>
                    <td>{l.lineNo}</td>
                    <td>{l.date ?? '—'}</td>
                    <td className="num"><Money value={l.amount} /></td>
                    <td>{l.reference ?? '—'}</td>
                    <td>{l.description ?? '—'}</td>
                    <td><StatusBadge status={l.status} />{l.errors.length > 0 && <span className="hint"> {l.errors.join(', ')}</span>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {preview.errorRows > 0 && <p className="field-error">{t('recon.fixErrors')}</p>}
          <ErrorMessage error={commit.error} />
          <div className="actions">
            <button type="button" className="btn btn-primary" disabled={preview.errorRows > 0 || commit.isPending}
                    onClick={() => commit.mutate()}>
              {t('recon.commit', { count: preview.validRows - preview.duplicateRows })}
            </button>
          </div>
        </div>
      )}
      {done && <p className="alert alert-ok" role="status">{t('recon.committedSummary', { ...done })}</p>}
    </form>
  );
}

function UnmatchedLines({ accountId }: { accountId: string }) {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const q = useQuery({
    queryKey: ['unmatched', apartmentId, accountId],
    queryFn: () => api<UnmatchedResponse>(`${base}/reconciliation/unmatched?accountId=${accountId}`),
  });
  return (
    <div className="panel">
      <h2>{t('recon.unmatchedTitle')}</h2>
      {q.isLoading && <Loading />}
      <ErrorMessage error={q.error} onRetry={() => q.refetch()} />
      {q.data && q.data.lines.length === 0 && <Empty>{t('recon.noUnmatched')}</Empty>}
      {q.data && q.data.lines.length > 0 && (
        <ul className="card-list">
          {q.data.lines.map((l) => (
            <LineCard key={l.id} line={l} entries={q.data.unmatchedEntries} locale={i18n.language} />
          ))}
        </ul>
      )}
    </div>
  );
}

function LineCard({ line, entries, locale }: { line: BankLine; entries: UnmatchedResponse['unmatchedEntries']; locale: string }) {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const [pick, setPick] = useState<string>(line.suggestedEntryId ?? '');
  const [manual, setManual] = useState(false);
  const [many, setMany] = useState<string[]>([]);
  const [ignoring, setIgnoring] = useState(false);
  const [reason, setReason] = useState('');
  const refresh = () => {
    void qc.invalidateQueries({ queryKey: ['unmatched', apartmentId] });
    void qc.invalidateQueries({ queryKey: ['dashboard', apartmentId] });
  };
  const match = useMutation({
    mutationFn: (ids: string[]) => api(`${base}/reconciliation/matches`, {
      method: 'POST', body: JSON.stringify({ bankLineId: line.id, cashbookEntryIds: ids }),
    }),
    onSuccess: refresh,
  });
  const ignore = useMutation({
    mutationFn: () => api(`${base}/reconciliation/lines/${line.id}/ignore`, { method: 'POST', body: JSON.stringify({ reason: reason.trim() }) }),
    onSuccess: refresh,
  });

  return (
    <li className="card recon-line">
      <div className="card-head">
        <strong>{formatDate(line.date, locale)} · <Money value={line.amount} strong /></strong>
        <StatusBadge status={line.status} />
      </div>
      <p className="hint">{[line.reference, line.description].filter(Boolean).join(' · ') || '—'}</p>
      {line.candidates.length === 0 ? <p className="hint">{t('recon.noCandidates')}</p> : (
        <fieldset>
          <legend>{t('recon.candidates')}</legend>
          <ul className="candidates">
            {line.candidates.map((c) => (
              <li key={c.entryId}>
                <label className="checkbox">
                  <input type="radio" name={`pick-${line.id}`} checked={pick === c.entryId} onChange={() => setPick(c.entryId)} />
                  <span>
                    {formatDate(c.effectiveDate, locale)} · {t(`accounts.kinds.${c.eventKind}`)} · {c.description ?? '—'}
                    {c.referenceMatch && <span className="badge badge-ok"> {t('recon.refMatch')}</span>}
                  </span>
                </label>
              </li>
            ))}
          </ul>
          <button type="button" className="btn btn-primary btn-small" disabled={!pick || match.isPending} onClick={() => match.mutate([pick])}>
            {t('recon.confirmMatch')}
          </button>
        </fieldset>
      )}
      <div className="actions">
        <button type="button" className="btn btn-secondary btn-small" onClick={() => setManual(!manual)}>{t('recon.matchManually')}</button>
        <button type="button" className="btn btn-secondary btn-small" onClick={() => setIgnoring(!ignoring)}>{t('recon.ignore')}</button>
      </div>
      {manual && (
        <fieldset>
          <ul className="candidates">
            {entries.map((e) => (
              <li key={e.id}>
                <label className="checkbox">
                  <input type="checkbox" checked={many.includes(e.id)}
                         onChange={() => setMany(many.includes(e.id) ? many.filter((x) => x !== e.id) : [...many, e.id])} />
                  <span>{formatDate(e.effectiveDate, locale)} · <Money value={e.amount} /> · {e.description ?? t(`accounts.kinds.${e.eventKind}`)}</span>
                </label>
              </li>
            ))}
          </ul>
          <button type="button" className="btn btn-primary btn-small" disabled={many.length === 0 || match.isPending} onClick={() => match.mutate(many)}>
            {t('recon.matchSelected')}
          </button>
        </fieldset>
      )}
      {ignoring && (
        <form onSubmit={(e) => { e.preventDefault(); ignore.mutate(); }}>
          <Field label={t('recon.ignoreReason')} value={reason} maxLength={300} required onChange={(e) => setReason(e.target.value)} />
          <button className="btn btn-secondary btn-small" disabled={!reason.trim() || ignore.isPending}>{t('recon.ignore')}</button>
        </form>
      )}
      <ErrorMessage error={match.error ?? ignore.error} />
    </li>
  );
}

function Settlements() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const list = useQuery({ queryKey: ['settlements', apartmentId], queryFn: () => api<Page<Settlement>>(`${base}/settlements?size=25`) });
  const gateways = useQuery({ queryKey: ['gateway-accounts', apartmentId], queryFn: () => api<GatewayAccount[]>(`${base}/gateway-accounts`) });
  const mockActive = (gateways.data ?? []).some((g) => g.provider === 'MOCK' && g.status === 'ACTIVE');
  const refresh = () => {
    for (const k of ['settlements', 'accounts', 'dashboard']) void qc.invalidateQueries({ queryKey: [k, apartmentId] });
  };
  const simulate = useMutation({
    mutationFn: () => api(`${base}/mock-gateway/settle`, { method: 'POST', body: JSON.stringify({ feeBasisPoints: 200 }) }),
    onSuccess: refresh,
  });
  const recheck = useMutation({
    mutationFn: (id: string) => api(`${base}/settlements/${id}/recheck`, { method: 'POST' }),
    onSuccess: refresh,
  });
  return (
    <div className="panel">
      <h2>{t('recon.settlementsTitle')}</h2>
      {(gateways.data ?? []).some((g) => g.provider !== 'MOCK' && g.status === 'ACTIVE') && <SettlementImport onDone={refresh} />}
      {mockActive && (
        <button type="button" className="btn btn-secondary btn-small" disabled={simulate.isPending} onClick={() => simulate.mutate()}>
          {t('recon.simulateSettlement')}
        </button>
      )}
      <ErrorMessage error={simulate.error ?? recheck.error} />
      {list.isLoading && <Loading />}
      <ErrorMessage error={list.error} />
      {list.data && list.data.items.length === 0 && <Empty>{t('recon.noSettlements')}</Empty>}
      {list.data && list.data.items.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('recon.settledOn')}</th>
                <th scope="col" className="num">{t('recon.gross')}</th>
                <th scope="col" className="num">{t('recon.fees')}</th>
                <th scope="col" className="num">{t('recon.refunds')}</th>
                <th scope="col" className="num">{t('recon.net')}</th>
                <th scope="col">{t('payments.status')}</th>
              </tr>
            </thead>
            <tbody>
              {list.data.items.map((s) => (
                <tr key={s.id}>
                  <td>{formatDate(s.settledOn, i18n.language)}<span className="hint"> {s.externalSettlementId}</span></td>
                  <td className="num"><Money value={s.gross} /></td>
                  <td className="num"><Money value={s.fees} /></td>
                  <td className="num"><Money value={s.refunds} /></td>
                  <td className="num"><Money value={s.net} strong /></td>
                  <td>
                    <StatusBadge status={s.status} />
                    {s.issues.length > 0 && (
                      <>
                        <ul className="issues" aria-label={t('recon.issues')}>{s.issues.map((i) => <li key={i}>{i}</li>)}</ul>
                        <button type="button" className="btn btn-secondary btn-small" disabled={recheck.isPending}
                                onClick={() => recheck.mutate(s.id)}>{t('recon.recheck')}</button>
                      </>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}

function ProviderEvents() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['payment-events', apartmentId], queryFn: () => api<PaymentEvent[]>(`${base}/payment-events?limit=100`) });
  const attention = (q.data ?? []).filter((e) => e.status === 'NEEDS_REVIEW' || e.status === 'DEAD' || e.status === 'RETRY');
  const retry = useMutation({
    mutationFn: (id: string) => api(`${base}/payment-events/${id}/retry`, { method: 'POST' }),
    onSuccess: () => {
      for (const k of ['payment-events', 'dashboard', 'payments']) void qc.invalidateQueries({ queryKey: [k, apartmentId] });
    },
  });
  return (
    <div className="panel">
      <h2>{t('recon.eventsTitle')}</h2>
      {q.isLoading && <Loading />}
      <ErrorMessage error={q.error ?? retry.error} />
      {q.data && attention.length === 0 && <Empty>{t('recon.noEvents')}</Empty>}
      {attention.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('recon.date')}</th>
                <th scope="col">{t('recon.eventType')}</th>
                <th scope="col">{t('payments.status')}</th>
                <th scope="col">{t('recon.attempts')}</th>
                <th scope="col">{t('recon.lastError')}</th>
                <th scope="col"><span className="sr-only">{t('app.actions')}</span></th>
              </tr>
            </thead>
            <tbody>
              {attention.map((e) => (
                <tr key={e.id}>
                  <td>{formatDate(e.receivedAt, i18n.language)}</td>
                  <td>{e.eventType}</td>
                  <td><StatusBadge status={e.status} /></td>
                  <td>{e.attempts}</td>
                  <td>{e.lastError ?? '—'}</td>
                  <td>
                    {(e.status === 'DEAD' || e.status === 'NEEDS_REVIEW') && (
                      <button type="button" className="btn btn-secondary btn-small" disabled={retry.isPending}
                              onClick={() => retry.mutate(e.id)}>{t('recon.retry')}</button>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}

/** Real providers: fetch and validate a provider settlement by its id (same checks as a settlement webhook). */
function SettlementImport({ onDone }: { onDone: () => void }) {
  const { t } = useTranslation();
  const base = useApiBase();
  const [id, setId] = useState('');
  const run = useMutation({
    mutationFn: () => api(base + '/settlements/import', { method: 'POST', body: JSON.stringify({ externalSettlementId: id.trim() }) }),
    onSuccess: () => { setId(''); onDone(); },
  });
  return (
    <form className="toolbar" onSubmit={(e) => { e.preventDefault(); run.mutate(); }}>
      <Field label={t('recon.settlementId')} value={id} maxLength={100} placeholder="setl_..." onChange={(e) => setId(e.target.value)} />
      <button className="btn btn-secondary btn-small" disabled={!id.trim() || run.isPending}>{t('recon.importSettlement')}</button>
      <ErrorMessage error={run.error} />
    </form>
  );
}
