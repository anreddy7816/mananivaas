/**
 * Minimal API client.
 * - Access token lives only in memory (never localStorage) — ADR-0004.
 * - Refresh token is an HttpOnly cookie; refresh/logout send the CSRF header.
 * - Errors are RFC 9457 problem details turned into ApiError with a stable `code`.
 */

export interface FieldError {
  field: string;
  code: string;
  message: string;
}

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
    public readonly fieldErrors: FieldError[] = [],
    public readonly correlationId?: string,
  ) {
    super(message);
  }
}

const CSRF_HEADERS = { 'X-Requested-With': 'myapartment' };

let accessToken: string | null = null;
let refreshInFlight: Promise<boolean> | null = null;
let onSessionLost: (() => void) | null = null;

export function setAccessToken(token: string | null) {
  accessToken = token;
}

export function hasAccessToken() {
  return accessToken !== null;
}

export function setSessionLostHandler(handler: () => void) {
  onSessionLost = handler;
}

async function toError(res: Response): Promise<ApiError> {
  try {
    const body = await res.json();
    return new ApiError(res.status, body.code ?? 'UNKNOWN', body.detail ?? res.statusText, body.errors ?? [], body.correlationId);
  } catch {
    return new ApiError(res.status, res.status === 0 ? 'NETWORK' : 'UNKNOWN', res.statusText);
  }
}

/** Uses the HttpOnly refresh cookie to obtain a new access token. Concurrent callers share one request. */
export function refreshSession(): Promise<boolean> {
  if (!refreshInFlight) {
    refreshInFlight = fetch('/api/v1/auth/refresh', { method: 'POST', credentials: 'same-origin', headers: CSRF_HEADERS })
      .then(async (res) => {
        if (!res.ok) {
          accessToken = null;
          return false;
        }
        const body = await res.json();
        accessToken = body.accessToken;
        return true;
      })
      .catch(() => false)
      .finally(() => {
        refreshInFlight = null;
      });
  }
  return refreshInFlight;
}

export async function api<T>(path: string, init: RequestInit = {}, retry = true): Promise<T> {
  const headers = new Headers(init.headers);
  if (accessToken) headers.set('Authorization', `Bearer ${accessToken}`);
  if (init.body && !(init.body instanceof FormData) && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  let res: Response;
  try {
    res = await fetch(path, { ...init, headers, credentials: 'same-origin' });
  } catch {
    throw new ApiError(0, 'NETWORK', 'Network unavailable');
  }
  if (res.status === 401 && retry && !path.startsWith('/api/v1/auth/')) {
    if (await refreshSession()) return api<T>(path, init, false);
    onSessionLost?.();
  }
  if (!res.ok) throw await toError(res);
  if (res.status === 204 || res.status === 202) return undefined as T;
  const type = res.headers.get('Content-Type') ?? '';
  return (type.includes('json') ? res.json() : res.text()) as Promise<T>;
}

/** Returns null when signed in, or the challenge token when a second step (authenticator code) is needed. */
export async function login(identifier: string, password: string): Promise<string | null> {
  const body = await api<{ accessToken?: string; mfaRequired?: boolean; mfaToken?: string }>('/api/v1/auth/login', {
    method: 'POST',
    body: JSON.stringify({ identifier, password }),
  });
  if (body.mfaRequired && body.mfaToken) return body.mfaToken;
  accessToken = body.accessToken ?? null;
  return null;
}

export type SecondFactor = { code: string } | { recoveryCode: string };

export async function verifyMfa(mfaToken: string, factor: SecondFactor): Promise<void> {
  const body = await api<{ accessToken: string }>('/api/v1/auth/mfa/verify', {
    method: 'POST',
    body: JSON.stringify({ mfaToken, ...factor }),
  });
  accessToken = body.accessToken;
}

export async function acceptInvite(token: string, password: string | undefined): Promise<string> {
  const body = await api<{ accessToken: string; apartmentId: string }>('/api/v1/auth/invite/accept', {
    method: 'POST',
    body: JSON.stringify({ token, password }),
  });
  accessToken = body.accessToken;
  return body.apartmentId;
}

export async function logout(): Promise<void> {
  try {
    await fetch('/api/v1/auth/logout', { method: 'POST', credentials: 'same-origin', headers: CSRF_HEADERS });
  } finally {
    accessToken = null;
  }
}

/** Downloads a file with the bearer token (no token in URLs). */
export async function download(path: string, fileName: string): Promise<void> {
  const headers = new Headers();
  if (accessToken) headers.set('Authorization', `Bearer ${accessToken}`);
  const res = await fetch(path, { headers, credentials: 'same-origin' });
  if (!res.ok) throw await toError(res);
  const url = URL.createObjectURL(await res.blob());
  const a = document.createElement('a');
  a.href = url;
  a.download = fileName;
  a.click();
  URL.revokeObjectURL(url);
}
