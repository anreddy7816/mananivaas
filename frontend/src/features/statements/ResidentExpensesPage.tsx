import { useState } from 'react';
import { useParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { AttachmentInfo, StatementSummary, StatementView } from '../../api/types';
import { Empty, ErrorMessage, Loading, SelectField } from '../../components/common';
import { formatPeriod, useApiBase } from '../billing/shared';
import { SnapshotView } from './StatementsPage';

/**
 * Screen 5 (/resident/expenses): published month totals by category and approved expense details,
 * with only the evidence an administrator shared with residents (redacted copies). Unpublished months
 * and private files are never sent to residents by the server.
 */
export function ResidentExpensesPage() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const list = useQuery({ queryKey: ['statements', apartmentId], queryFn: () => api<StatementSummary[]>(`${base}/statements`) });
  const published = (list.data ?? []).filter((s) => s.status === 'PUBLISHED');
  const [chosen, setChosen] = useState('');
  const id = chosen || published[0]?.id || '';
  const detail = useQuery({
    queryKey: ['statement', apartmentId, id],
    enabled: !!id,
    queryFn: () => api<StatementView>(`${base}/statements/${id}`),
  });
  const attachments = useQuery({
    queryKey: ['statement', apartmentId, id, 'attachments'],
    enabled: !!id,
    queryFn: () => api<Record<string, AttachmentInfo[]>>(`${base}/statements/${id}/attachments`),
  });

  return (
    <section>
      <h1>{t('residentExpenses.title')}</h1>
      <p className="hint">{t('residentExpenses.help')}</p>
      {list.isLoading && <Loading />}
      <ErrorMessage error={list.error} onRetry={() => list.refetch()} />
      {list.data && published.length === 0 && <Empty>{t('statements.none')}</Empty>}
      {published.length > 0 && (
        <SelectField label={t('statements.month')} value={id} onChange={(e) => setChosen(e.target.value)}>
          {published.map((s) => <option key={s.id} value={s.id}>{formatPeriod(s.period, i18n.language)}</option>)}
        </SelectField>
      )}
      {detail.isLoading && <Loading />}
      <ErrorMessage error={detail.error} />
      {detail.data && <SnapshotView snapshot={detail.data.snapshot} attachments={attachments.data} />}
    </section>
  );
}
