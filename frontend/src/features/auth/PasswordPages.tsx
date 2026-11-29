import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router';
import { useTranslation } from 'react-i18next';
import { api, ApiError } from '../../api/client';
import { useAuth } from '../../auth/AuthContext';
import { Field } from '../../components/common';
import { LanguageSwitch } from '../../components/LanguageSwitch';
import { ThemeToggle } from '../../components/ThemeToggle';

/** Tokens arrive in the URL fragment (#token=...) so they are never sent to servers or logs. */
function tokenFromHash(): string {
  const params = new URLSearchParams(window.location.hash.replace(/^#/, ''));
  return params.get('token') ?? '';
}

function AuthCard({ title, children }: { title: string; children: React.ReactNode }) {
  const { t } = useTranslation();
  return (
    <div className="auth-page">
      <div className="auth-card">
        <div className="auth-header">
          <h1>{t('app.name')}</h1>
          <div className="auth-tools">
            <ThemeToggle />
            <LanguageSwitch />
          </div>
        </div>
        <h2>{title}</h2>
        {children}
        <p>
          <Link to="/login">{t('auth.backToSignIn')}</Link>
        </p>
      </div>
    </div>
  );
}

export function ForgotPasswordPage() {
  const { t } = useTranslation();
  const [identifier, setIdentifier] = useState('');
  const [sent, setSent] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await api('/api/v1/auth/password-reset/request', { method: 'POST', body: JSON.stringify({ identifier }) });
      setSent(true);
    } catch (err) {
      setError(err instanceof ApiError && err.code === 'RATE_LIMITED' ? t('auth.rateLimited') : t('errors.generic'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthCard title={t('auth.resetTitle')}>
      {sent ? (
        <div className="alert alert-ok" role="status">
          {t('auth.resetSent')}
        </div>
      ) : (
        <form onSubmit={submit} noValidate>
          <p>{t('auth.resetHelp')}</p>
          {error && <div className="alert alert-error">{error}</div>}
          <Field label={t('auth.identifier')} value={identifier} onChange={(e) => setIdentifier(e.target.value)} required autoComplete="username" />
          <button className="btn btn-primary btn-block" disabled={busy || !identifier.trim()}>
            {t('auth.resetSend')}
          </button>
        </form>
      )}
    </AuthCard>
  );
}

function usePasswordPair() {
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const mismatch = confirm.length > 0 && password !== confirm;
  return { password, setPassword, confirm, setConfirm, mismatch };
}

export function ResetPasswordPage() {
  const { t } = useTranslation();
  const [token] = useState(tokenFromHash);
  const p = usePasswordPair();
  const [done, setDone] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (p.mismatch || p.password.length < 10) return;
    setError(null);
    try {
      await api('/api/v1/auth/password-reset/confirm', { method: 'POST', body: JSON.stringify({ token, newPassword: p.password }) });
      setDone(true);
    } catch (err) {
      setError(err instanceof ApiError && err.code === 'TOKEN_INVALID' ? t('auth.tokenInvalid') : t('errors.generic'));
    }
  }

  return (
    <AuthCard title={t('auth.resetTitle')}>
      {done ? (
        <div className="alert alert-ok" role="status">
          {t('auth.resetDone')}
        </div>
      ) : (
        <form onSubmit={submit} noValidate>
          {(!token || error) && <div className="alert alert-error">{error ?? t('auth.tokenInvalid')}</div>}
          <Field label={t('auth.newPassword')} type="password" autoComplete="new-password" hint={t('auth.passwordHint')}
                 value={p.password} onChange={(e) => p.setPassword(e.target.value)} minLength={10} />
          <Field label={t('auth.confirmPassword')} type="password" autoComplete="new-password"
                 value={p.confirm} onChange={(e) => p.setConfirm(e.target.value)} error={p.mismatch ? t('auth.passwordMismatch') : undefined} />
          <button className="btn btn-primary btn-block" disabled={!token || p.mismatch || p.password.length < 10}>
            {t('app.save')}
          </button>
        </form>
      )}
    </AuthCard>
  );
}

export function AcceptInvitePage() {
  const { t } = useTranslation();
  const { completeInvite } = useAuth();
  const navigate = useNavigate();
  const [token] = useState(tokenFromHash);
  const p = usePasswordPair();
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (p.mismatch) return;
    setBusy(true);
    setError(null);
    try {
      const { apartmentId } = await completeInvite(token, p.password || undefined);
      window.history.replaceState(null, '', window.location.pathname); // drop token from the address bar
      navigate(`/s/${apartmentId}`, { replace: true });
    } catch (err) {
      if (err instanceof ApiError && err.code === 'TOKEN_INVALID') setError(t('auth.tokenInvalid'));
      else if (err instanceof ApiError && err.fieldErrors.some((f) => f.code === 'PASSWORD_POLICY')) setError(t('auth.passwordHint'));
      else setError(t('errors.generic'));
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthCard title={t('auth.inviteTitle')}>
      <form onSubmit={submit} noValidate>
        <p>{t('auth.inviteHelp')}</p>
        {(!token || error) && <div className="alert alert-error">{error ?? t('auth.tokenInvalid')}</div>}
        <Field label={t('auth.newPassword')} type="password" autoComplete="new-password" hint={t('auth.passwordHint')}
               value={p.password} onChange={(e) => p.setPassword(e.target.value)} />
        <Field label={t('auth.confirmPassword')} type="password" autoComplete="new-password"
               value={p.confirm} onChange={(e) => p.setConfirm(e.target.value)} error={p.mismatch ? t('auth.passwordMismatch') : undefined} />
        <button className="btn btn-primary btn-block" disabled={!token || busy || p.mismatch}>
          {t('auth.inviteAccept')}
        </button>
      </form>
    </AuthCard>
  );
}
