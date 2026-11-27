import { useTranslation } from 'react-i18next';
import { useAuth } from '../../auth/AuthContext';
import { Empty } from '../../components/common';
import { useMembership } from '../../components/Layout';

/**
 * Screen 2 (/resident/home). Dues, due dates and "Pay now" arrive with billing (M2/M3); until then
 * the page shows only real data — no placeholder amounts (spec §3: no fake live values).
 */
export function ResidentHomePage() {
  const { t } = useTranslation();
  const { me } = useAuth();
  const membership = useMembership();
  if (!membership || !me) return null;
  return (
    <section>
      <h1>{t('resident.title')}</h1>
      <p className="muted">{me.fullName}</p>
      <h2>{t('resident.myFlats')}</h2>
      {membership.flats.length === 0 ? (
        <Empty>{t('resident.noFlats')}</Empty>
      ) : (
        <ul className="card-list">
          {membership.flats.map((f) => (
            <li key={f.flatId} className="card">
              <strong>{f.label}</strong>
            </li>
          ))}
        </ul>
      )}
      <div className="alert alert-info">{t('resident.duesComing')}</div>
    </section>
  );
}
