import { useState } from 'react';
import { useParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { WaterDelivery, WaterSummary } from '../../api/types';
import { Empty, ErrorMessage, Loading, SelectField } from '../../components/common';
import { formatDate } from '../../lib/format';
import { Money, periodStart, StatusBadge, todayIst, useApiBase } from '../billing/shared';

/**
 * Screen 6 (/water): tanker count, litres, total cost and weighted ₹/litre computed on the server
 * (total cost ÷ total litres), per supplier, plus the delivery log. Read-only here for everyone;
 * deliveries are recorded as water-tanker expenses by treasurers/admins.
 */
export function WaterPage() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const today = todayIst();
  const [months, setMonths] = useState(1);
  const from = periodStart(today, -(months - 1));
  const to = today;
  const summary = useQuery({
    queryKey: ['water', apartmentId, 'summary', from, to],
    queryFn: () => api<WaterSummary>(`${base}/water/summary?from=${from}&to=${to}`),
  });
  const deliveries = useQuery({
    queryKey: ['water', apartmentId, 'deliveries', from, to],
    queryFn: () => api<WaterDelivery[]>(`${base}/water/deliveries?from=${from}&to=${to}`),
  });
  const s = summary.data;

  return (
    <section>
      <div className="page-head">
        <h1>{t('water.title')}</h1>
        <SelectField label={t('water.range')} value={String(months)} onChange={(e) => setMonths(Number(e.target.value))}>
          <option value="1">{t('water.thisMonth')}</option>
          <option value="3">{t('water.lastMonths', { count: 3 })}</option>
          <option value="12">{t('water.lastMonths', { count: 12 })}</option>
        </SelectField>
      </div>
      <p className="hint">{formatDate(from, i18n.language)} – {formatDate(to, i18n.language)}</p>
      {summary.isLoading && <Loading />}
      <ErrorMessage error={summary.error} onRetry={() => summary.refetch()} />
      {s && (
        <dl className="kpis">
          <div className="kpi"><dt>{t('water.tankers')}</dt><dd><strong>{s.tankers}</strong></dd></div>
          <div className="kpi"><dt>{t('water.litres')}</dt><dd><strong>{s.litres.toLocaleString('en-IN')}</strong></dd></div>
          <div className="kpi"><dt>{t('water.totalCost')}</dt><dd><Money value={s.totalCost} strong /></dd></div>
          <div className="kpi"><dt>{t('water.perLitre')}</dt><dd><strong>{s.pricePerLitre ? `₹${s.pricePerLitre}` : '—'}</strong></dd></div>
        </dl>
      )}
      {s && s.suppliers.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <caption>{t('water.bySupplier')}</caption>
            <thead>
              <tr>
                <th scope="col">{t('water.supplier')}</th>
                <th scope="col" className="num">{t('water.tankers')}</th>
                <th scope="col" className="num">{t('water.litres')}</th>
                <th scope="col" className="num">{t('water.totalCost')}</th>
                <th scope="col" className="num">{t('water.perLitre')}</th>
              </tr>
            </thead>
            <tbody>
              {s.suppliers.map((v) => (
                <tr key={v.vendorId}>
                  <td>{v.vendorName}</td>
                  <td className="num">{v.tankers}</td>
                  <td className="num">{v.litres.toLocaleString('en-IN')}</td>
                  <td className="num"><Money value={v.totalCost} /></td>
                  <td className="num">{v.pricePerLitre ? `₹${v.pricePerLitre}` : '—'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <h2>{t('water.log')}</h2>
      <ErrorMessage error={deliveries.error} />
      {deliveries.data && deliveries.data.length === 0 && <Empty>{t('water.none')}</Empty>}
      {deliveries.data && deliveries.data.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('water.date')}</th>
                <th scope="col">{t('water.supplier')}</th>
                <th scope="col" className="num">{t('water.litres')}</th>
                <th scope="col" className="num">{t('water.cost')}</th>
                <th scope="col" className="num">{t('water.perLitre')}</th>
                <th scope="col">{t('expenses.status')}</th>
              </tr>
            </thead>
            <tbody>
              {deliveries.data.map((d) => (
                <tr key={d.expenseId}>
                  <td>{formatDate(d.deliveryDate, i18n.language)}</td>
                  <td>{d.vendorName}</td>
                  <td className="num">{d.litres.toLocaleString('en-IN')}</td>
                  <td className="num"><Money value={d.amount} /></td>
                  <td className="num">₹{d.pricePerLitre}</td>
                  <td><StatusBadge status={d.status} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
