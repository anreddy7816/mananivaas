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
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<Form>({ resolver: zodResolver(schema) });

  const onSubmit = handleSubmit(async (values) => {
    setError(null);
    try {
      const me = await signIn(values.identifier, values.password);
      navigate(homePath(me), { replace: true });
    } catch (e) {
      if (e instanceof ApiError && e.code === 'RATE_LIMITED') setError(t('auth.rateLimited'));
      else if (e instanceof ApiError && e.code === 'NETWORK') setError(t('errors.network'));
      else if (e instanceof ApiError && e.status === 401) setError(t('auth.invalid'));
      else setError(t('errors.generic'));
    }
  });

  return (
    <div className="auth-page">
      <div className="auth-card">
        <div className="auth-header">
          <h1>{t('app.name')}</h1>
          <LanguageSwitch />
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
