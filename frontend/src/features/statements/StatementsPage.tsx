import { useState } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api, ApiError, download } from '../../api/client';
import type { AttachmentInfo, StatementSnapshot, StatementSummary, StatementView } from '../../api/types';
import { Empty, ErrorMessage, Field, Loading } from '../../components/common';
import { isAdmin, isStaff, useMembership } from '../../components/Layout';
import { formatDate } from '../../lib/format';
import { formatPeriod, isZero, Money, periodStart, StatusBadge, todayIst, useApiBase } from '../billing/shared';

/**
 * Screen 10 (/statements): opening, inflows, outflows, closing, unpaid items and reconciliation
 * status. Staff preview, lock (versions), publish (admin) and reopen with a reason (admin); residents
 * see published versions only. All figures come from the server snapshot.
 */
export function StatementsPage() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const membership = useMembership();
  const staff = isStaff(membership);
  const qc = useQueryClient();
  const [period, setPeriod] = useState(periodStart(todayIst(), -1));
  const [preview, setPreview] = useState<StatementSnapshot | null>(null);
  const [selected, setSelected] = useState<string | null>(null);
  const list = useQuery({ queryKey: ['statements', apartmentId], queryFn: () => api<StatementSummary[]>(`${base}/statements`) });
  const refresh = () => void qc.invalidateQueries({ queryKey: ['statements', apartmentId] });

  const runPreview = useMutation({
    mutationFn: () => api<StatementSnapshot>(`${base}/statements/preview`, { method: 'POST', body: JSON.stringify({ period }) }),
    onSuccess: (s) => { setPreview(s); setSelected(null); },
  });
  const lock = useMutation({
    mutationFn: (acknowledgeWarnings: boolean) =>
      api<StatementView>(`${base}/statements`, { method: 'POST', body: JSON.stringify({ period, acknowledgeWarnings }) }),
    onSuccess: (v) => { setPreview(null); setSelected(v.statement.id); refresh(); },
  });
  const needsAck = lock.error instanceof ApiError && lock.error.code === 'STATEMENT_HAS_WARNINGS';

  return (
    <section>
      <h1>{t('statements.title')}</h1>
      {staff && (
        <div className="panel">
          <h2>{t('statements.prepare')}</h2>
          <div className="toolbar">
            <Field label={t('statements.month')} type="month" value={period.slice(0, 7)} max={periodStart(todayIst(), -1).slice(0, 7)}
                   onChange={(e) => e.target.value && setPeriod(`${e.target.value}-01`)} />
            <button type="button" className="btn btn-secondary" disabled={runPreview.isPending} onClick={() => runPreview.mutate()}>
              {t('statements.preview')}
            </button>
          </div>
          <ErrorMessage error={runPreview.error} />
          {preview && (
            <>
              <p className="hint">{t('statements.previewHint')}</p>
              <SnapshotView snapshot={preview} />
              {needsAck ? (
                <div className="alert alert-warn">
                  <p>{t('statements.warningsConfirm')}</p>
                  <button type="button" className="btn btn-primary" disabled={lock.isPending} onClick={() => lock.mutate(true)}>
                    {t('statements.lockAnyway')}
                  </button>
                </div>
              ) : <ErrorMessage error={lock.error} />}
              {!needsAck && (
                <button type="button" className="btn btn-primary" disabled={lock.isPending} onClick={() => lock.mutate(false)}>
                  {t('statements.lock')}
                </button>
              )}
            </>
          )}
        </div>
      )}

      <h2>{t('statements.versions')}</h2>
      {list.isLoading && <Loading />}
      <ErrorMessage error={list.error} onRetry={() => list.refetch()} />
      {list.data && list.data.length === 0 && <Empty>{staff ? t('statements.noneStaff') : t('statements.none')}</Empty>}
      {list.data && list.data.length > 0 && (
        <ul className="card-list">
          {list.data.map((s) => (
            <li key={s.id} className="card">
              <div className="card-head">
                <button type="button" className="link-button" onClick={() => { setSelected(s.id); setPreview(null); }}>
                  {formatPeriod(s.period, i18n.language)} · {t('statements.version', { version: s.version })}
                </button>
                <StatusBadge status={s.status} />
              </div>
              <p>{t('statements.closing')}: <Money value={s.closingTotal} strong /></p>
              {s.reopenReason && <p className="hint">{t('statements.reopenedBecause')}: {s.reopenReason}</p>}
            </li>
          ))}
        </ul>
      )}
      {selected && <StatementDetail key={selected} id={selected} onChanged={refresh} canPublish={isAdmin(membership)} />}
    </section>
  );
}

function StatementDetail({ id, onChanged, canPublish }: { id: string; onChanged: () => void; canPublish: boolean }) {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const [reason, setReason] = useState('');
  const [reopening, setReopening] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const q = useQuery({ queryKey: ['statement', apartmentId, id], queryFn: () => api<StatementView>(`${base}/statements/${id}`) });
  const attachments = useQuery({
    queryKey: ['statement', apartmentId, id, 'attachments'],
    queryFn: () => api<Record<string, AttachmentInfo[]>>(`${base}/statements/${id}/attachments`),
  });
  const done = () => { void qc.invalidateQueries({ queryKey: ['statement', apartmentId, id] }); onChanged(); };
  const publish = useMutation({ mutationFn: () => api(`${base}/statements/${id}/publish`, { method: 'POST' }), onSuccess: done });
  const reopen = useMutation({
    mutationFn: () => api(`${base}/statements/${id}/reopen`, { method: 'POST', body: JSON.stringify({ reason: reason.trim() }) }),
    onSuccess: () => { setReopening(false); setReason(''); done(); },
  });
  const v = q.data;
  if (q.isLoading) return <Loading />;
  if (!v) return <ErrorMessage error={q.error} />;
  const lang = i18n.language === 'te-IN' ? 'te-IN' : 'en-IN';
  const file = async (kind: 'pdf' | 'csv') => {
    setError(null);
    try {
      const month = v.statement.period.slice(0, 7);
      await download(`${base}/statements/${id}/${kind}${kind === 'pdf' ? `?locale=${lang}` : ''}`,
        `statement-${month}-v${v.statement.version}.${kind}`);
    } catch (e) {
      setError(e);
    }
  };

  return (
    <div className="panel">
      <div className="page-head">
        <h2>{formatPeriod(v.statement.period, i18n.language)} · {t('statements.version', { version: v.statement.version })}</h2>
        <StatusBadge status={v.statement.status} />
      </div>
      <div className="actions">
        <button type="button" className="btn btn-secondary btn-small" onClick={() => void file('pdf')}>{t('statements.downloadPdf')}</button>
        <button type="button" className="btn btn-secondary btn-small" onClick={() => void file('csv')}>{t('statements.downloadCsv')}</button>
        {canPublish && v.statement.status === 'LOCKED' && (
          <button type="button" className="btn btn-primary btn-small" disabled={publish.isPending} onClick={() => publish.mutate()}>
            {t('statements.publish')}
          </button>
        )}
        {canPublish && v.statement.status !== 'REOPENED' && (
          <button type="button" className="btn btn-danger btn-small" onClick={() => setReopening(!reopening)}>{t('statements.reopen')}</button>
        )}
      </div>
      {reopening && (
        <form onSubmit={(e) => { e.preventDefault(); reopen.mutate(); }}>
          <p className="hint">{t('statements.reopenHint')}</p>
          <Field label={t('statements.reopenReason')} value={reason} maxLength={500} required onChange={(e) => setReason(e.target.value)} />
          <button className="btn btn-danger btn-small" disabled={!reason.trim() || reopen.isPending}>{t('statements.reopen')}</button>
        </form>
      )}
      <ErrorMessage error={publish.error ?? reopen.error ?? error} />
      <SnapshotView snapshot={v.snapshot} attachments={attachments.data} />
    </div>
  );
}

export function SnapshotView({ snapshot: s, attachments }: { snapshot: StatementSnapshot; attachments?: Record<string, AttachmentInfo[]> }) {
  const { t, i18n } = useTranslation();
  const base = useApiBase();
  const [error, setError] = useState<unknown>(null);
  const te = i18n.language === 'te-IN';
  return (
    <div className="snapshot">
      <dl className="kv">
        <dt>{t('statements.opening')}</dt><dd><Money value={s.totals.opening} /></dd>
        <dt>+ {t('statements.collections')}</dt><dd><Money value={s.totals.collections} /></dd>
        <dt>− {t('statements.expensesPaid')}</dt><dd><Money value={s.totals.expensesPaid} /></dd>
        {!isZero(s.totals.gatewayFees) && (<><dt>− {t('statements.fees')}</dt><dd><Money value={s.totals.gatewayFees} /></dd></>)}
        <dt><strong>{t('statements.closing')}</strong></dt><dd><Money value={s.totals.closing} strong /></dd>
      </dl>
      <div className="table-wrap" tabIndex={0}>
        <table>
          <caption>{t('statements.accounts')}</caption>
          <thead>
            <tr>
              <th scope="col">{t('accounts.name')}</th>
              <th scope="col" className="num">{t('statements.opening')}</th>
              <th scope="col" className="num">{t('statements.in')}</th>
              <th scope="col" className="num">{t('statements.out')}</th>
              <th scope="col" className="num">{t('statements.closing')}</th>
            </tr>
          </thead>
          <tbody>
            {s.accounts.map((a) => (
              <tr key={a.id}>
                <td>{a.name} <span className="hint">({t(`accounts.types.${a.type}`)})</span></td>
                <td className="num"><Money value={a.opening} /></td>
                <td className="num"><Money value={a.inflows} /></td>
                <td className="num"><Money value={a.outflows} /></td>
                <td className="num"><Money value={a.closing} /></td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {s.categories.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <caption>{t('statements.byCategory')}</caption>
            <tbody>
              {s.categories.map((c) => (
                <tr key={c.code}><td>{te ? c.labelTe : c.labelEn}</td><td className="num"><Money value={c.amount} /></td></tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {s.water.tankers > 0 && (
        <p>{t('statements.water', { tankers: s.water.tankers, litres: s.water.litres.toLocaleString('en-IN') })} <Money value={s.water.totalCost} />
          {s.water.pricePerLitre && <span className="hint"> · ₹{s.water.pricePerLitre}/L</span>}</p>
      )}
      {s.expenses.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <caption>{t('statements.expenseLines')}</caption>
            <thead>
              <tr>
                <th scope="col">{t('expenses.date')}</th>
                <th scope="col">{t('expenses.category')}</th>
                <th scope="col">{t('expenses.payee')}</th>
                <th scope="col">{t('expenses.description')}</th>
                <th scope="col" className="num">{t('statements.paidInMonth')}</th>
                {attachments && <th scope="col">{t('expenses.attachments')}</th>}
              </tr>
            </thead>
            <tbody>
              {s.expenses.map((e) => (
                <tr key={e.id}>
                  <td>{formatDate(e.incurredDate, i18n.language)}</td>
                  <td>{te ? e.labelTe : e.labelEn}</td>
                  <td>{e.payee}</td>
                  <td>{e.description}{e.litres && <span className="hint"> · {e.litres.toLocaleString('en-IN')} L</span>}</td>
                  <td className="num"><Money value={e.paidInPeriod} /></td>
                  {attachments && (
                    <td>
                      {(attachments[e.id] ?? []).filter((a) => a.downloadable).map((a) => (
                        <button key={a.id} type="button" className="link-button" onClick={async () => {
                          setError(null);
                          try { await download(`${base}/attachments/${a.id}`, a.fileName); } catch (err) { setError(err); }
                        }}>{a.fileName}</button>
                      ))}
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <ErrorMessage error={error} />
      <h3>{t('statements.disclosures')}</h3>
      <dl className="kv">
        <dt>{t('statements.pendingDues')}</dt><dd><Money value={s.disclosures.pendingDues} /></dd>
        <dt>{t('statements.unpaidExpenses')}</dt><dd><Money value={s.disclosures.approvedUnpaidExpenses} /></dd>
      </dl>
      <p className="hint">{t('statements.asAt', { date: formatDate(s.disclosures.asAt, i18n.language) })}</p>
      {s.warnings.length > 0 && (
        <div className="alert alert-warn">
          <p>{t('statements.warnings')}</p>
          <ul>{s.warnings.map((w) => <li key={w}>{t(`statements.warning.${w.split(':')[0]}`, { defaultValue: w })}</li>)}</ul>
        </div>
      )}
      <p className="hint">{t('statements.notStatutory')}</p>
    </div>
  );
}
