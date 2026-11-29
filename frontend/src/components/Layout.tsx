import { NavLink, Outlet, useNavigate, useParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { useAuth } from '../auth/AuthContext';
import { LanguageSwitch } from './LanguageSwitch';
import { ThemeToggle } from './ThemeToggle';
import { OfflineBanner } from './common';
import type { MembershipView } from '../api/types';

export function useMembership(): MembershipView | undefined {
  const { apartmentId } = useParams();
  const { me } = useAuth();
  return me?.memberships.find((m) => m.apartmentId === apartmentId);
}

export function isStaff(m: MembershipView | undefined) {
  return !!m && (m.roles.includes('APARTMENT_ADMIN') || m.roles.includes('TREASURER'));
}

export function isAdmin(m: MembershipView | undefined) {
  return !!m && m.roles.includes('APARTMENT_ADMIN');
}

/** Mobile-first shell: header + nav (a sidebar from 900px up). */
export function Layout() {
  const { t } = useTranslation();
  const { me, signOut } = useAuth();
  const navigate = useNavigate();
  const membership = useMembership();
  const base = membership ? `/s/${membership.apartmentId}` : '';

  return (
    <div className="shell">
      <a className="skip-link" href="#main">
        {t('app.skipToContent')}
      </a>
      <header className="topbar">
        <div className="brand">
          <span className="brand-name">{t('app.name')}</span>
          {membership && <span className="society-name">{membership.apartmentName}</span>}
        </div>
        <div className="topbar-actions">
          <ThemeToggle />
          <LanguageSwitch />
          <button
            type="button"
            className="btn btn-secondary"
            onClick={async () => {
              await signOut();
              navigate('/login', { replace: true });
            }}
          >
            {t('auth.signOut')}
          </button>
        </div>
      </header>
      <div className="body">
        <nav className="sidenav" aria-label="main">
          <ul>
            {membership && (
              <>
                {isStaff(membership) && (
                  <>
                    <li>
                      <NavLink to={`${base}/admin/dashboard`}>{t('nav.dashboard')}</NavLink>
                    </li>
                    <li>
                      <NavLink to={`${base}/admin/dues`}>{t('nav.dues')}</NavLink>
                    </li>
                    <li>
                      <NavLink to={`${base}/admin/payments`}>{t('nav.payments')}</NavLink>
                    </li>
                    <li>
                      <NavLink to={`${base}/admin/invoices`}>{t('nav.invoices')}</NavLink>
                    </li>
                    <li>
                      <NavLink to={`${base}/admin/accounts`}>{t('nav.accounts')}</NavLink>
                    </li>
                    <li>
                      <NavLink to={`${base}/admin/expenses`}>{t('nav.expenses')}</NavLink>
                    </li>
                    <li>
                      <NavLink to={`${base}/admin/reconciliation`}>{t('nav.reconciliation')}</NavLink>
                    </li>
                    <li>
                      <NavLink to={`${base}/admin/billing`}>{t('nav.billing')}</NavLink>
                    </li>
                  </>
                )}
                {(membership.roles.includes('RESIDENT') || membership.flats.length > 0) && (
                  <>
                    <li>
                      <NavLink to={`${base}/resident/home`}>{t('nav.home')}</NavLink>
                    </li>
                    <li>
                      <NavLink to={`${base}/resident/payments`}>{t('nav.myPayments')}</NavLink>
                    </li>
                    <li>
                      <NavLink to={`${base}/resident/expenses`}>{t('nav.societyExpenses')}</NavLink>
                    </li>
                  </>
                )}
                <li>
                  <NavLink to={`${base}/notices`}>{t('nav.notices')}</NavLink>
                </li>
                <li>
                  <NavLink to={`${base}/water`}>{t('nav.water')}</NavLink>
                </li>
                <li>
                  <NavLink to={`${base}/statements`}>{t('nav.statements')}</NavLink>
                </li>
                {isStaff(membership) && (
                  <>
                    <li>
                      <NavLink to={`${base}/admin/flats`}>{t('nav.flats')}</NavLink>
                    </li>
                    <li>
                      <NavLink to={`${base}/admin/members`}>{t('nav.members')}</NavLink>
                    </li>
                  </>
                )}
                {isAdmin(membership) && (
                  <>
                    <li>
                      <NavLink to={`${base}/admin/import`}>{t('nav.import')}</NavLink>
                    </li>
                    <li>
                      <NavLink to={`${base}/admin/audit`}>{t('nav.audit')}</NavLink>
                    </li>
                  </>
                )}
                <li>
                  <NavLink to={`${base}/settings`}>{t('nav.settings')}</NavLink>
                </li>
                <li>
                  <NavLink to={`${base}/profile`}>{t('nav.profile')}</NavLink>
                </li>
              </>
            )}
            {me?.superAdmin && (
              <li>
                <NavLink to="/platform">{t('nav.platform')}</NavLink>
              </li>
            )}
            {me && me.memberships.length > 1 && (
              <li>
                <NavLink to="/select">{t('society.switch')}</NavLink>
              </li>
            )}
          </ul>
        </nav>
        <main id="main" tabIndex={-1}>
          <OfflineBanner />
          {membership?.apartmentStatus === 'SUSPENDED' && <div className="alert alert-warn">{t('society.suspended')}</div>}
          <Outlet />
        </main>
      </div>
    </div>
  );
}
