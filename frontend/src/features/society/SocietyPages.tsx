import { Link, Navigate } from 'react-router';
import { useTranslation } from 'react-i18next';
import { useAuth } from '../../auth/AuthContext';
import { Empty } from '../../components/common';
import { isStaff, useMembership } from '../../components/Layout';

export function SelectSocietyPage() {
  const { t } = useTranslation();
  const { me } = useAuth();
  if (!me) return null;
  return (
    <section>
      <h1>{t('society.select')}</h1>
      {me.memberships.length === 0 ? (
        <Empty>{t('society.none')}</Empty>
      ) : (
        <ul className="card-list">
          {me.memberships.map((m) => (
            <li key={m.apartmentId}>
              <Link className="card-link" to={`/s/${m.apartmentId}`}>
                <strong>{m.apartmentName}</strong>
                <span className="muted">{m.roles.map((r) => t(`role.${r}`)).join(', ')}</span>
                {m.apartmentStatus === 'SUSPENDED' && <span className="badge badge-warn">{t('society.suspended')}</span>}
              </Link>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

/** /s/:apartmentId — staff land on flats, residents on their home. */
export function SocietyIndex() {
  const membership = useMembership();
  if (!membership) return <Navigate to="/select" replace />;
  return <Navigate to={isStaff(membership) ? 'admin/dashboard' : 'resident/home'} replace />;
}
