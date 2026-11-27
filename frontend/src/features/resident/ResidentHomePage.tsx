import { Link, useParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { DuesResponse } from '../../api/types';
import { useAuth } from '../../auth/AuthContext';
import { Empty, ErrorMessage, Loading } from '../../components/common';
import { useMembership } from '../../components/Layout';
import { formatDate } from '../../lib/format';
import { isZero, Money, StatusBadge, useApiBase } from '../billing/shared';

/**
 * Screen 2 (/resident/home): each of the resident's flats with its real dues, oldest due date and arrears,
 * straight from the server (the API returns only the caller's own flats). Online "Pay now" arrives in M3;
 * until then residents pay the society directly and the treasurer records it.
 */
export function ResidentHomePage() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const { me } = useAuth();
  const membership = useMembership();
  const base = useApiBase();
  const dues = useQuery({
    queryKey: ['dues', apartmentId, 'own'],
    enabled: !!membership && membership.flats.length > 0,
    queryFn: () => api<DuesResponse>(`${base}/dues?size=50`),
  });
  if (!membership || !me) return null;

  return (
    <section>
      <h1>{t('resident.title')}</h1>
      <p className="muted">{me.fullName}</p>
      <h2>{t('resident.myFlats')}</h2>
      {membership.flats.length === 0 && <Empty>{t('resident.noFlats')}</Empty>}
      {membership.flats.length > 0 && (
        <ul className="card-list">
          {membership.flats.map((f) => {
            const row = dues.data?.page.items.find((r) => r.flatId === f.flatId);
            return (
              <li key={f.flatId} className="card">
                <div className="card-head">
                  <strong>{f.label}</strong>
                  {row && <StatusBadge status={row.status} />}
                </div>
                {!dues.data ? null : !row ? (
                  <p className="hint">{t('resident.noBills')}</p>
                ) : (
                  <dl className="kv">
                    <dt>{t('resident.outstanding')}</dt>
                    <dd><Money value={row.outstanding} strong /></dd>
                    <dt>{t('dues.current')}</dt>
                    <dd><Money value={row.currentDue} /></dd>
                    {!isZero(row.arrears) && (<><dt>{t('dues.arrears')}</dt><dd><Money value={row.arrears} /></dd></>)}
                    {row.oldestDueDate && (<><dt>{t('resident.dueBy')}</dt><dd>{formatDate(row.oldestDueDate, i18n.language)}</dd></>)}
                    {!isZero(row.advanceCredit) && (<><dt>{t('dues.credit')}</dt><dd><Money value={row.advanceCredit} /></dd></>)}
                  </dl>
                )}
              </li>
            );
          })}
        </ul>
      )}
      {dues.isLoading && <Loading />}
      <ErrorMessage error={dues.error} onRetry={() => dues.refetch()} />
      <p className="hint">{t('resident.howToPay')}</p>
      <Link className="btn btn-secondary" to={`/s/${apartmentId}/resident/payments`}>{t('resident.history')}</Link>
    </section>
  );
}
