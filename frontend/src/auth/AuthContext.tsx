import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import * as client from '../api/client';
import type { Me } from '../api/types';
import { rememberLocale, takePreLoginChoice } from '../i18n';

type Status = 'loading' | 'anonymous' | 'authenticated';

interface AuthState {
  status: Status;
  me: Me | null;
  sessionExpired: boolean;
  /** Resolves to the signed-in user, or to `{ mfaToken }` when an authenticator code is needed next. */
  signIn: (identifier: string, password: string) => Promise<Me | { mfaToken: string }>;
  completeMfa: (mfaToken: string, factor: client.SecondFactor) => Promise<Me>;
  /** Adopts a new access token issued by the server (e.g. after enabling MFA) and reloads the user. */
  adoptToken: (accessToken: string) => Promise<Me>;
  completeInvite: (token: string, password?: string) => Promise<{ me: Me; apartmentId: string }>;
  signOut: () => Promise<void>;
  reloadMe: () => Promise<Me | null>;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [status, setStatus] = useState<Status>('loading');
  const [me, setMe] = useState<Me | null>(null);
  const [sessionExpired, setSessionExpired] = useState(false);

  const loadMe = useCallback(async () => {
    let m = await client.api<Me>('/api/v1/me');
    const chosen = takePreLoginChoice();
    if (chosen && chosen !== m.locale) {
      // The language picked on the sign-in screen is saved as the user's preference.
      m = await client.api<Me>('/api/v1/me/preferences', { method: 'PATCH', body: JSON.stringify({ locale: chosen }) });
    }
    setMe(m);
    setStatus('authenticated');
    setSessionExpired(false);
    rememberLocale(m.locale);
    return m;
  }, []);

  const clearSession = useCallback(() => {
    client.setAccessToken(null);
    queryClient.clear(); // never leave one user's data cached for the next
    setMe(null);
    setStatus('anonymous');
  }, [queryClient]);

  useEffect(() => {
    client.setSessionLostHandler(() => {
      clearSession();
      setSessionExpired(true);
    });
    // Restore a session from the HttpOnly refresh cookie, if any.
    client.refreshSession().then((ok) => {
      if (ok) {
        loadMe().catch(() => clearSession());
      } else {
        setStatus('anonymous');
      }
    });
  }, [clearSession, loadMe]);

  const value = useMemo<AuthState>(
    () => ({
      status,
      me,
      sessionExpired,
      signIn: async (identifier, password) => {
        queryClient.clear();
        const mfaToken = await client.login(identifier, password);
        if (mfaToken) return { mfaToken };
        return loadMe();
      },
      completeMfa: async (mfaToken, factor) => {
        await client.verifyMfa(mfaToken, factor);
        return loadMe();
      },
      adoptToken: async (accessToken) => {
        client.setAccessToken(accessToken);
        queryClient.clear();
        return loadMe();
      },
      completeInvite: async (token, password) => {
        queryClient.clear();
        const apartmentId = await client.acceptInvite(token, password);
        return { me: await loadMe(), apartmentId };
      },
      signOut: async () => {
        await client.logout();
        clearSession();
      },
      reloadMe: async () => (client.hasAccessToken() ? loadMe() : null),
    }),
    [status, me, sessionExpired, loadMe, clearSession, queryClient],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthState {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth outside AuthProvider');
  return ctx;
}
