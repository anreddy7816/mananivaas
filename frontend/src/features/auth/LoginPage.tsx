import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { Link, useNavigate } from 'react-router';
import { useTranslation } from 'react-i18next';
import { useAuth } from '../../auth/AuthContext';
import { ApiError } from '../../api/client';
import { Field } from '../../components/common';
import { LanguageSwitch } from '../../components/LanguageSwitch';
import { ThemeToggle } from '../../components/ThemeToggle';
import { homePath } from '../../routes/homePath';

const schema = z.object({
  identifier: z.string().trim().min(1).max(254),
  password: z.string().min(1).max(128),
});
type Form = z.infer<typeof schema>;

export function LoginPage() {
  const { t } = useTranslation();
  const { signIn, sessionExpired } = useAuth();
  const navigate = useNavigate();
  const [error, setError] = useState<string | null>(null);
  const [mfaToken, setMfaToken] = useState<string | null>(null);
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<Form>({ resolver: zodResolver(schema) });

  const onSubmit = handleSubmit(async (values) => {
    setError(null);
    try {
      const result = await signIn(values.identifier, values.password);
      if ('mfaToken' in result) setMfaToken(result.mfaToken);
      else navigate(homePath(result), { replace: true });
    } catch (e) {
      if (e instanceof ApiError && e.code === 'RATE_LIMITED') setError(t('auth.rateLimited'));
      else if (e instanceof ApiError && e.code === 'NETWORK') setError(t('errors.network'));
      else if (e instanceof ApiError && e.status === 401) setError(t('auth.invalid'));
      else setError(t('errors.generic'));
    }
  });

  if (mfaToken) {
    return <SecondStep mfaToken={mfaToken} onRestart={() => setMfaToken(null)} />;
  }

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
        <h2>{t('auth.signIn')}</h2>
        {sessionExpired && <div className="alert alert-warn">{t('auth.sessionExpired')}</div>}
        {error && (
          <div className="alert alert-error" role="alert">
            {error}
          </div>
        )}
        <form onSubmit={onSubmit} noValidate>
          <Field
            label={t('auth.identifier')}
            autoComplete="username"
            inputMode="email"
            error={errors.identifier ? t('errors.required') : undefined}
            {...register('identifier')}
          />
          <Field
            label={t('auth.password')}
            type="password"
            autoComplete="current-password"
            error={errors.password ? t('errors.required') : undefined}
            {...register('password')}
          />
          <button type="submit" className="btn btn-primary btn-block" disabled={isSubmitting}>
            {isSubmitting ? t('app.loading') : t('auth.signIn')}
          </button>
        </form>
        <p>
          <Link to="/forgot-password">{t('auth.forgot')}</Link>
        </p>
      </div>
    </div>
  );
}

/** Second sign-in step: a 6-digit code from the authenticator app, or a one-time recovery code. */
function SecondStep({ mfaToken, onRestart }: { mfaToken: string; onRestart: () => void }) {
  const { t } = useTranslation();
  const { completeMfa } = useAuth();
  const navigate = useNavigate();
  const [useRecovery, setUseRecovery] = useState(false);
  const [value, setValue] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const v = value.trim();
    if (useRecovery ? v.length < 10 : !/^[0-9]{6}$/.test(v)) {
      setError(t(useRecovery ? 'mfa.recoveryFormat' : 'mfa.codeFormat'));
      return;
    }
    setError(null);
    setBusy(true);
    try {
      const me = await completeMfa(mfaToken, useRecovery ? { recoveryCode: v } : { code: v });
      navigate(homePath(me), { replace: true });
    } catch (err) {
      if (err instanceof ApiError && err.code === 'MFA_CHALLENGE_INVALID') {
        onRestart();
        return;
      }
      if (err instanceof ApiError && err.code === 'RATE_LIMITED') setError(t('auth.rateLimited'));
      else if (err instanceof ApiError && err.code === 'NETWORK') setError(t('errors.network'));
      else if (err instanceof ApiError && err.status === 401) setError(t('mfa.codeInvalid'));
      else setError(t('errors.generic'));
      setBusy(false);
    }
  };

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
        <h2>{t('mfa.signInTitle')}</h2>
        <p>{t(useRecovery ? 'mfa.recoveryHelp' : 'mfa.signInHelp')}</p>
        {error && (
          <div className="alert alert-error" role="alert">
            {error}
          </div>
        )}
        <form onSubmit={submit} noValidate>
          <Field
            key={useRecovery ? 'recovery' : 'code'}
            label={t(useRecovery ? 'mfa.recoveryCode' : 'mfa.code')}
            autoComplete={useRecovery ? 'off' : 'one-time-code'}
            inputMode={useRecovery ? 'text' : 'numeric'}
            maxLength={useRecovery ? 20 : 6}
            autoFocus
            value={value}
            onChange={(e) => setValue(e.target.value)}
          />
          <button type="submit" className="btn btn-primary btn-block" disabled={busy}>
            {busy ? t('app.loading') : t('mfa.verify')}
          </button>
        </form>
        <p>
          <button type="button" className="btn btn-link" onClick={() => { setUseRecovery(!useRecovery); setValue(''); setError(null); }}>
            {t(useRecovery ? 'mfa.useCode' : 'mfa.useRecovery')}
          </button>
        </p>
        <p>
          <button type="button" className="btn btn-link" onClick={onRestart}>
            {t('auth.backToSignIn')}
          </button>
        </p>
      </div>
    </div>
  );
}
