import { useState, type FormEvent } from 'react';
import { Link, useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api, download } from '../../api/client';
import type { CreditApplication, DueStatus, DuesResponse, GenerateResult, InvoicePreview, ReminderResult } from '../../api/types';
import { Empty, ErrorMessage, Field, Loading, Pager, SelectField } from '../../components/common';
import { formatDate } from '../../lib/format';
import { formatPeriod, isZero, Money, periodStart, StatusBadge, todayIst, useApiBase, useIdempotencyKey } from './shared';
import { ManualPaymentForm } from './ManualPaymentForm';

const STATUSES: DueStatus[] = ['OVERDUE', 'DUE', 'CREDIT', 'PAID'];

/** Screen 8 (/admin/dues): who owes what, monthly invoice generation and manual payment entry. */
export function DuesPage() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const [q, setQ] = useState('');
  const [status, setStatus] = useState<'' | DueStatus>('');
  const [page, setPage] = useState(0);
  const [payFlat, setPayFlat] = useState<{ id: string; label: string } | null>(null);
  const [credit, setCredit] = useState<CreditApplication | null>(null);
  const [reminded, setReminded] = useState<ReminderResult | null>(null);

  const dues = useQuery({
    queryKey: ['dues', apartmentId, q, status, page],
    queryFn: () =>
      api<DuesResponse>(`${base}/dues?page=${page}&size=25${q ? `&q=${encodeURIComponent(q)}` : ''}${status ? `&status=${status}` : ''}`),
  });

  const applyCredit = useMutation({
    mutationFn: (flatId: string) => api<CreditApplication>(`${base}/flats/${flatId}/apply-credit`, { method: 'POST' }),
    onSuccess: (r) => {
      setCredit(r);
      void qc.invalidateQueries({ queryKey: ['dues', apartmentId] });
      void qc.invalidateQueries({ queryKey: ['dashboard', apartmentId] });
    },
  });

  const remind = useMutation({
    mutationFn: (flatIds: string[]) => api<ReminderResult>(`${base}/reminders`, { method: 'POST', body: JSON.stringify({ flatIds }) }),
    onSuccess: setReminded,
  });

  return (
    <section>
      <div className="page-head">
        <h1>{t('dues.title')}</h1>
        <DuesExport />
      </div>
      {dues.data && (
        <dl className="kpis kpis-compact">
          <div className="kpi">
            <dt>{t('dues.totalOutstanding')}</dt>
            <dd><Money value={dues.data.totalOutstanding} strong /></dd>
          </div>
          <div className="kpi">
            <dt>{t('dues.flatsWithDues')}</dt>
            <dd>{dues.data.flatsWithDues}</dd>
          </div>
          <div className="kpi">
            <dt>{t('dues.overdueFlats')}</dt>
            <dd>{dues.data.overdueFlats}</dd>
          </div>
        </dl>
      )}

      <form className="toolbar" role="search" onSubmit={(e) => e.preventDefault()}>
        <Field label={t('app.search')} placeholder={t('dues.searchPlaceholder')} value={q}
               onChange={(e) => { setQ(e.target.value); setPage(0); }} />
        <SelectField label={t('dues.status')} value={status}
                     onChange={(e) => { setStatus(e.target.value as '' | DueStatus); setPage(0); }}>
          <option value="">{t('app.all')}</option>
          {STATUSES.map((s) => <option key={s} value={s}>{t(`status.${s}`)}</option>)}
        </SelectField>
      </form>

      <div className="actions">
        <button type="button" className="btn btn-secondary btn-small" disabled={remind.isPending} onClick={() => remind.mutate([])}>
          {t('dues.remindOverdue')}
        </button>
      </div>
      <ErrorMessage error={remind.error} />
      {reminded && (
        <p className="alert alert-info" role="status">{t('dues.remindResult', { ...reminded })}</p>
      )}
      {credit && (
        <div className="alert alert-info" role="status">
          {isZero(credit.applied) ? t('dues.creditNothing') : <>{t('dues.creditApplied')} <Money value={credit.applied} /></>}
        </div>
      )}
      <ErrorMessage error={applyCredit.error} />

      {dues.isLoading && <Loading />}
      <ErrorMessage error={dues.error} onRetry={() => dues.refetch()} />
      {dues.data && dues.data.page.items.length === 0 && <Empty>{t('dues.none')}</Empty>}
      {dues.data && dues.data.page.items.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('dues.flat')}</th>
                <th scope="col">{t('dues.responsible')}</th>
                <th scope="col" className="num">{t('dues.current')}</th>
                <th scope="col" className="num">{t('dues.arrears')}</th>
                <th scope="col" className="num">{t('dues.outstanding')}</th>
                <th scope="col" className="num">{t('dues.credit')}</th>
                <th scope="col">{t('dues.age')}</th>
                <th scope="col">{t('dues.status')}</th>
                <th scope="col"><span className="sr-only">{t('app.actions')}</span></th>
              </tr>
            </thead>
            <tbody>
              {dues.data.page.items.map((r) => (
                <tr key={r.flatId}>
                  <td><Link to={`/s/${apartmentId}/admin/invoices?flatId=${r.flatId}`}>{r.flatLabel}</Link></td>
                  <td>{r.responsibleName ?? '—'}</td>
                  <td className="num"><Money value={r.currentDue} /></td>
                  <td className="num"><Money value={r.arrears} /></td>
                  <td className="num"><Money value={r.outstanding} strong /></td>
                  <td className="num">{isZero(r.advanceCredit) ? '—' : <Money value={r.advanceCredit} />}</td>
                  <td>{r.ageDays != null ? t('dues.days', { count: r.ageDays }) : '—'}
                    {r.oldestDueDate && <span className="hint"> {formatDate(r.oldestDueDate, i18n.language)}</span>}</td>
                  <td><StatusBadge status={r.status} /></td>
                  <td className="actions">
                    <button type="button" className="btn btn-secondary btn-small"
                            onClick={() => setPayFlat({ id: r.flatId, label: r.flatLabel })}>
                      {t('dues.recordPayment')}
                    </button>
                    {!isZero(r.outstanding) && (
                      <button type="button" className="btn btn-secondary btn-small" disabled={remind.isPending}
                              onClick={() => remind.mutate([r.flatId])}>
                        {t('dues.remind')}
                      </button>
                    )}
                    {!isZero(r.advanceCredit) && !isZero(r.outstanding) && (
                      <button type="button" className="btn btn-secondary btn-small" disabled={applyCredit.isPending}
                              onClick={() => applyCredit.mutate(r.flatId)}>
                        {t('dues.applyCredit')}
                      </button>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <Pager page={dues.data.page.page} totalPages={dues.data.page.totalPages} onPage={setPage} />
        </div>
      )}

      {payFlat && (
        <ManualPaymentForm
          key={payFlat.id}
          flatId={payFlat.id}
          flatLabel={payFlat.label}
          onClose={() => setPayFlat(null)}
        />
      )}

      <GeneratePanel currentPeriod={dues.data?.currentPeriod ?? periodStart(todayIst())} locale={i18n.language} />
    </section>
  );
}

/** Preview first (writes nothing), then generate with an Idempotency-Key. Re-running is safe. */
function GeneratePanel({ currentPeriod, locale }: { currentPeriod: string; locale: string }) {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const [period, setPeriod] = useState(currentPeriod);
  const [key, renewKey] = useIdempotencyKey();
  const options = [-2, -1, 0, 1].map((o) => periodStart(currentPeriod, o));

  const preview = useMutation({
    mutationFn: () => api<InvoicePreview>(`${base}/invoices/preview`, { method: 'POST', body: JSON.stringify({ period }) }),
  });
  const generate = useMutation({
    mutationFn: () =>
      api<GenerateResult>(`${base}/invoices/generate`, {
        method: 'POST',
        headers: { 'Idempotency-Key': key() },
        body: JSON.stringify({ period }),
      }),
    onSuccess: () => {
      renewKey();
      preview.reset();
      for (const k of ['dues', 'dashboard', 'invoices']) void qc.invalidateQueries({ queryKey: [k, apartmentId] });
    },
  });
  const p = preview.data;

  return (
    <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); generate.reset(); preview.mutate(); }}>
      <h2>{t('dues.generateTitle')}</h2>
      <SelectField label={t('dues.period')} value={period}
                   onChange={(e) => { setPeriod(e.target.value); preview.reset(); generate.reset(); }}>
        {options.map((o) => <option key={o} value={o}>{formatPeriod(o, locale)}</option>)}
      </SelectField>
      <button className="btn btn-secondary" disabled={preview.isPending}>{t('dues.preview')}</button>
      <ErrorMessage error={preview.error} />
      {p && (
        <div className="preview">
          <p>{t('dues.previewSummary', { count: p.newCount, issued: p.alreadyIssuedCount })} <Money value={p.newTotal} strong /></p>
          {p.withoutResponsibleCount > 0 && <p className="hint">{t('dues.withoutResponsible', { count: p.withoutResponsibleCount })}</p>}
          {p.errorCount > 0 && (
            <div className="alert alert-error" role="alert">
              <p>{t('dues.previewErrors', { count: p.errorCount })}</p>
              <ul>
                {p.rows.filter((r) => r.status === 'ERROR').slice(0, 20).map((r) => <li key={r.flatId}>{r.flatLabel}: {r.error}</li>)}
              </ul>
            </div>
          )}
          <button type="button" className="btn btn-primary" disabled={generate.isPending || p.newCount === 0 || p.errorCount > 0}
                  onClick={() => generate.mutate()}>
            {t('dues.generate', { count: p.newCount })}
          </button>
        </div>
      )}
      <ErrorMessage error={generate.error} />
      {generate.data && (
        <div className="alert alert-success" role="status">
          {t('dues.generated', { count: generate.data.invoicesCreated })} <Money value={generate.data.totalAmount} />
        </div>
      )}
    </form>
  );
}

/** Society-wide dues export (staff): CSV is formula-safe; PDF embeds Telugu-capable fonts. */
function DuesExport() {
  const { t, i18n } = useTranslation();
  const base = useApiBase();
  const [error, setError] = useState<unknown>(null);
  const run = async (format: 'csv' | 'pdf') => {
    setError(null);
    try {
      const lang = i18n.language === 'te-IN' ? 'te-IN' : 'en-IN';
      await download(`${base}/exports/dues?format=${format}&locale=${lang}`, `dues.${format}`);
    } catch (e) {
      setError(e);
    }
  };
  return (
    <div className="actions">
      <button type="button" className="btn btn-secondary btn-small" onClick={() => void run('csv')}>{t('dues.exportCsv')}</button>
      <button type="button" className="btn btn-secondary btn-small" onClick={() => void run('pdf')}>{t('dues.exportPdf')}</button>
      <ErrorMessage error={error} />
    </div>
  );
}
