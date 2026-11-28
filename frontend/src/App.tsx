import { BrowserRouter, Navigate, Route, Routes, useLocation } from 'react-router';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider, useAuth } from './auth/AuthContext';
import { Layout } from './components/Layout';
import { Loading } from './components/common';
import { LoginPage } from './features/auth/LoginPage';
import { AcceptInvitePage, ForgotPasswordPage, ResetPasswordPage } from './features/auth/PasswordPages';
import { SelectSocietyPage, SocietyIndex } from './features/society/SocietyPages';
import { ResidentHomePage } from './features/resident/ResidentHomePage';
import { lazy, Suspense } from 'react';

// Staff billing screens are split out of the initial bundle (residents and the login page never load them).
const DashboardPage = lazy(() => import('./features/billing/DashboardPage').then((m) => ({ default: m.DashboardPage })));
const DuesPage = lazy(() => import('./features/billing/DuesPage').then((m) => ({ default: m.DuesPage })));
const PaymentsPage = lazy(() => import('./features/billing/PaymentsPage').then((m) => ({ default: m.PaymentsPage })));
const InvoicesPage = lazy(() => import('./features/billing/InvoicesPage').then((m) => ({ default: m.InvoicesPage })));
const InvoiceDetailPage = lazy(() => import('./features/billing/InvoicesPage').then((m) => ({ default: m.InvoiceDetailPage })));
const AccountsPage = lazy(() => import('./features/billing/AccountsPage').then((m) => ({ default: m.AccountsPage })));
const BillingSettingsPage = lazy(() => import('./features/billing/BillingSettingsPage').then((m) => ({ default: m.BillingSettingsPage })));
const ResidentPaymentsPage = lazy(() => import('./features/resident/ResidentPaymentsPage').then((m) => ({ default: m.ResidentPaymentsPage })));
const FlatsPage = lazy(() => import('./features/admin/FlatsPage').then((m) => ({ default: m.FlatsPage })));
const MembersPage = lazy(() => import('./features/admin/MembersPage').then((m) => ({ default: m.MembersPage })));
const ImportPage = lazy(() => import('./features/admin/ImportPage').then((m) => ({ default: m.ImportPage })));
const SettingsPage = lazy(() => import('./features/admin/SettingsAuditPages').then((m) => ({ default: m.SettingsPage })));
const AuditPage = lazy(() => import('./features/admin/SettingsAuditPages').then((m) => ({ default: m.AuditPage })));
const PlatformPage = lazy(() => import('./features/platform/PlatformPage').then((m) => ({ default: m.PlatformPage })));
const NoticesPage = lazy(() => import('./features/notices/NoticesPage').then((m) => ({ default: m.NoticesPage })));
const SecurityPage = lazy(() => import('./features/profile/SecurityPage').then((m) => ({ default: m.SecurityPage })));
const ProfilePage = lazy(() => import('./features/profile/ProfilePage').then((m) => ({ default: m.ProfilePage })));
const ResidentPayPage = lazy(() => import('./features/payments/ResidentPayPage').then((m) => ({ default: m.ResidentPayPage })));
const MockCheckoutPage = lazy(() => import('./features/payments/MockCheckoutPage').then((m) => ({ default: m.MockCheckoutPage })));
const OrderStatusPage = lazy(() => import('./features/payments/OrderStatusPage').then((m) => ({ default: m.OrderStatusPage })));
const ReconciliationPage = lazy(() => import('./features/reconciliation/ReconciliationPage').then((m) => ({ default: m.ReconciliationPage })));
const ExpensesPage = lazy(() => import('./features/expenses/ExpensesPage').then((m) => ({ default: m.ExpensesPage })));
const WaterPage = lazy(() => import('./features/expenses/WaterPage').then((m) => ({ default: m.WaterPage })));
const StatementsPage = lazy(() => import('./features/statements/StatementsPage').then((m) => ({ default: m.StatementsPage })));
const ResidentExpensesPage = lazy(() => import('./features/statements/ResidentExpensesPage').then((m) => ({ default: m.ResidentExpensesPage })));

function Lazy({ children }: { children: ReactNode }) {
  return <Suspense fallback={<Loading />}>{children}</Suspense>;
}
import { homePath } from './routes/homePath';
import type { ReactNode } from 'react';
import { ApiError } from './api/client';

export function createQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        staleTime: 30_000,
        retry: (count, err) => !(err instanceof ApiError && err.status >= 400 && err.status < 500) && count < 2,
        refetchOnWindowFocus: false,
      },
      mutations: { retry: false }, // never auto-retry writes (no duplicate mutations)
    },
  });
}

function RequireAuth({ children }: { children: ReactNode }) {
  const { status, me } = useAuth();
  const location = useLocation();
  if (status === 'loading') return <Loading />;
  if (status === 'anonymous') return <Navigate to="/login" replace />;
  // Admin MFA (spec §8): privileged users without a verified session must set up two-step verification first.
  if (me?.mfa?.required && !me.mfa.satisfied && location.pathname !== '/security') return <Navigate to="/security" replace />;
  return <>{children}</>;
}

function Home() {
  const { status, me } = useAuth();
  if (status === 'loading') return <Loading />;
  if (!me) return <Navigate to="/login" replace />;
  return <Navigate to={homePath(me)} replace />;
}

function PublicOnly({ children }: { children: ReactNode }) {
  const { status, me } = useAuth();
  if (status === 'loading') return <Loading />;
  if (me) return <Navigate to={homePath(me)} replace />;
  return <>{children}</>;
}

export function AppRoutes() {
  return (
    <Routes>
      <Route path="/login" element={<PublicOnly><LoginPage /></PublicOnly>} />
      <Route path="/forgot-password" element={<ForgotPasswordPage />} />
      <Route path="/reset-password" element={<ResetPasswordPage />} />
      <Route path="/invite" element={<AcceptInvitePage />} />
      <Route element={<RequireAuth><Layout /></RequireAuth>}>
        <Route path="/select" element={<SelectSocietyPage />} />
        <Route path="/platform" element={<Lazy><PlatformPage /></Lazy>} />
        <Route path="/profile" element={<Lazy><ProfilePage /></Lazy>} />
        <Route path="/security" element={<Lazy><SecurityPage /></Lazy>} />
        <Route path="/s/:apartmentId">
          <Route index element={<SocietyIndex />} />
          <Route path="resident/home" element={<ResidentHomePage />} />
          <Route path="resident/payments" element={<Lazy><ResidentPaymentsPage /></Lazy>} />
          <Route path="resident/pay" element={<Lazy><ResidentPayPage /></Lazy>} />
          <Route path="resident/pay/checkout/:checkoutRef" element={<Lazy><MockCheckoutPage /></Lazy>} />
          <Route path="resident/pay/orders/:orderId" element={<Lazy><OrderStatusPage /></Lazy>} />
          <Route path="resident/invoices/:invoiceId" element={<Lazy><InvoiceDetailPage /></Lazy>} />
          <Route path="admin/dashboard" element={<Lazy><DashboardPage /></Lazy>} />
          <Route path="admin/dues" element={<Lazy><DuesPage /></Lazy>} />
          <Route path="admin/payments" element={<Lazy><PaymentsPage /></Lazy>} />
          <Route path="admin/invoices" element={<Lazy><InvoicesPage /></Lazy>} />
          <Route path="admin/invoices/:invoiceId" element={<Lazy><InvoiceDetailPage /></Lazy>} />
          <Route path="admin/accounts" element={<Lazy><AccountsPage /></Lazy>} />
          <Route path="admin/reconciliation" element={<Lazy><ReconciliationPage /></Lazy>} />
          <Route path="admin/expenses" element={<Lazy><ExpensesPage /></Lazy>} />
          <Route path="water" element={<Lazy><WaterPage /></Lazy>} />
          <Route path="statements" element={<Lazy><StatementsPage /></Lazy>} />
          <Route path="resident/expenses" element={<Lazy><ResidentExpensesPage /></Lazy>} />
          <Route path="admin/billing" element={<Lazy><BillingSettingsPage /></Lazy>} />
          <Route path="admin/flats" element={<Lazy><FlatsPage /></Lazy>} />
          <Route path="admin/members" element={<Lazy><MembersPage /></Lazy>} />
          <Route path="admin/import" element={<Lazy><ImportPage /></Lazy>} />
          <Route path="admin/audit" element={<Lazy><AuditPage /></Lazy>} />
          <Route path="settings" element={<Lazy><SettingsPage /></Lazy>} />
          <Route path="notices" element={<Lazy><NoticesPage /></Lazy>} />
          <Route path="profile" element={<Lazy><ProfilePage /></Lazy>} />
        </Route>
      </Route>
      <Route path="/" element={<Home />} />
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

const queryClient = createQueryClient();

export default function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </BrowserRouter>
    </QueryClientProvider>
  );
}
