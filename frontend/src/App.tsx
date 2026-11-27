import { BrowserRouter, Navigate, Route, Routes } from 'react-router';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider, useAuth } from './auth/AuthContext';
import { Layout } from './components/Layout';
import { Loading } from './components/common';
import { LoginPage } from './features/auth/LoginPage';
import { AcceptInvitePage, ForgotPasswordPage, ResetPasswordPage } from './features/auth/PasswordPages';
import { SelectSocietyPage, SocietyIndex } from './features/society/SocietyPages';
import { ResidentHomePage } from './features/resident/ResidentHomePage';
import { FlatsPage } from './features/admin/FlatsPage';
import { MembersPage } from './features/admin/MembersPage';
import { ImportPage } from './features/admin/ImportPage';
import { AuditPage, SettingsPage } from './features/admin/SettingsAuditPages';
import { PlatformPage } from './features/platform/PlatformPage';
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
  const { status } = useAuth();
  if (status === 'loading') return <Loading />;
  if (status === 'anonymous') return <Navigate to="/login" replace />;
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
        <Route path="/platform" element={<PlatformPage />} />
        <Route path="/s/:apartmentId">
          <Route index element={<SocietyIndex />} />
          <Route path="resident/home" element={<ResidentHomePage />} />
          <Route path="admin/flats" element={<FlatsPage />} />
          <Route path="admin/members" element={<MembersPage />} />
          <Route path="admin/import" element={<ImportPage />} />
          <Route path="admin/audit" element={<AuditPage />} />
          <Route path="settings" element={<SettingsPage />} />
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
